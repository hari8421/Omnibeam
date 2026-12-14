package dev.omnibeam

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import org.eclipse.paho.client.mqttv3.*
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

fun obj(vararg fields: Pair<String, Any>) = JSONObject().apply { fields.forEach { put(it.first,it.second) } }
val http = OkHttpClient.Builder().connectTimeout(6,TimeUnit.SECONDS).followRedirects(false).build()

class Link(url: String) : Closeable {
    private val events = Channel<String>(64)
    private val opened = CompletableDeferred<Unit>()
    private val socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
        override fun onMessage(webSocket: WebSocket, text: String) { events.trySend(text) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { events.close(IOException("TV disconnected")) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            opened.completeExceptionally(t)
            events.close(t)
        }
    })
    suspend fun ready() = withTimeout(8000) { opened.await() }
    fun send(value: String) { check(socket.send(value)) { "TV connection closed" } }
    suspend fun receive(match: (JSONObject) -> Boolean): JSONObject = withTimeout(45000) {
        var message: JSONObject
        do {
            message = JSONObject(events.receive())
            check(message.optString("type") != "error") { message.optString("error", "TV rejected command") }
            check(message.optString("event") !in listOf("ms.channel.unauthorized", "ms.channel.timeOut")) { "TV denied remote access" }
        } while (!match(message))
        message
    }
    override fun close() { socket.cancel(); events.cancel() }
}

private fun Device.authority(defaultPort: Int) =
    if (':' in endpoint) endpoint else "$endpoint:$defaultPort"

class Network(ctx: Context) : Closeable {
    private val prefs = ctx.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    private var main: Link? = null
    private var pointer: Link? = null
    private var active: Device? = null
    val android = GoogleRemote(ctx)

    suspend fun send(d: Device, key: String, password: String) {
        if (active?.id != d.id) { close(); active = d }
        try {
            when (d.kind) {
                "Roku" -> withContext(Dispatchers.IO) {
                    val request = Request.Builder().url("http://${d.authority(8060)}/keypress/$key").post(ByteArray(0).toRequestBody()).build()
                    http.newCall(request).execute().use { check(it.isSuccessful) { "Roku returned HTTP ${it.code}. Check Control by mobile apps on the TV." } }
                }
                "Samsung" -> {
                    val link = main ?: Link("ws://${d.authority(8001)}/api/v2/channels/samsung.remote.control?name=T21uaWJlYW0%3D").also {
                        main = it; it.ready(); it.receive { m -> m.optString("event") == "ms.channel.connect" }
                    }
                    link.send(obj("method" to "ms.remote.control", "params" to obj("Cmd" to "Click", "DataOfCmd" to key, "Option" to "false", "TypeOfRemote" to "SendRemoteKey")).toString())
                }
                "LG webOS" -> lg(d,key)
                "Google TV" -> withContext(Dispatchers.IO) { android.key(d,key.toInt()) }
                "MQTT" -> withContext(Dispatchers.IO) {
                    val client = MqttClient(d.endpoint, MqttClient.generateClientId(), MemoryPersistence())
                    client.timeToWait = 8000
                    try {
                        client.connect(MqttConnectOptions().apply {
                            connectionTimeout = 6
                            if (d.topic.contains('\n')) {
                                userName = d.topic.substringAfter('\n'); this.password = password.toCharArray()
                            }
                        })
                        client.publish(d.topic.substringBefore('\n'), key.toByteArray(), 1, false)
                    } finally { try { if (client.isConnected) client.disconnect() } finally { client.close() } }
                }
            }
        } catch (e: Exception) { close(); throw e }
    }
    private suspend fun lg(d: Device, key: String) {
        val link = main ?: Link("ws://${d.authority(3000)}").also {
            main = it
            it.ready()
            val registration = obj("pairingType" to "PROMPT", "manifest" to obj("manifestVersion" to 1,
                "appVersion" to "1.0", "permissions" to JSONArray(listOf("CONTROL_MOUSE_AND_KEYBOARD", "CONTROL_AUDIO", "CONTROL_POWER"))))
            prefs.getString("lg-${d.id}",null)?.let { token -> registration.put("client-key",token) }
            it.send(obj("id" to "register","type" to "register","payload" to registration).toString())
            val token = it.receive { m -> m.optString("type") == "registered" }.getJSONObject("payload").getString("client-key")
            prefs.edit().putString("lg-${d.id}",token).apply()
        }
        suspend fun request(uri: String): JSONObject {
            val id = UUID.randomUUID().toString()
            link.send(obj("type" to "request","id" to id,"uri" to "ssap://$uri").toString())
            return link.receive { it.optString("id") == id }.getJSONObject("payload")
        }
        if ('/' in key) { request(key); return }
        val buttons = pointer ?: run {
            val path = request("com.webos.service.networkinput/getPointerInputSocket").getString("socketPath")
            val uri = URI(path)
            require(uri.host.equals(d.endpoint.substringBefore(':'),true) && uri.scheme == "ws") { "Unexpected webOS input endpoint" }
            Link(path).also { pointer = it; it.ready() }
        }
        buttons.send("type:button\nname:$key\n\n")
    }
    override fun close() { main?.close(); pointer?.close(); main = null; pointer = null; active = null; android.close() }
}
