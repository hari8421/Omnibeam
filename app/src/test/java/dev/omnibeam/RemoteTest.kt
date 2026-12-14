package dev.omnibeam

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.*
import okhttp3.mockwebserver.*
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class RemoteTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private fun device(kind: String) = Device(id=1,name="Test",room="Office",kind=kind,endpoint="127.0.0.1")

    @Test fun activityLaunches() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            assertTrue(controller.get().window.decorView.isShown)
        }
    }

    @Test fun offlineProfilesAndSavedClimate() = runBlocking {
        val store = Store(ctx)
        try {
            val library = store.catalog.library()
            val profiles = library.search("Sony")
            assertTrue(profiles.isNotEmpty())
            val keys = library.keys(profiles.first())
            val signal = library.signal(profiles.first(), keys.first())
            assertTrue(Infrared.wave(signal,false).pulses.isNotEmpty())
            val id = store.home.remotes().add(device("AC").copy(id=0))
            val original = store.home.remotes().all().first().single { it.id == id }
            store.home.remotes().update(adjust(adjust(original,"up"),"swing"))
            val saved = store.home.remotes().all().first().single { it.id == id }
            assertEquals(25,saved.temp)
            assertTrue(saved.swing)
        } finally { store.home.close(); store.catalog.close() }
    }

    @Test fun fullClimatePacketAndRepeat() {
        val d = device("AC").copy(power=true,temp=22,mode=0,fan=1,swing=true)
        val frame = Infrared.acBytes(d)
        assertArrayEquals(intArrayOf(0x23,0xcb,0x26,1,0,32,24,6,0x36,0x79,0,0,0,0,0,0,0,2), frame)
        val wave = Infrared.climate(d)
        val first = wave.pulses.take(291)
        assertEquals(first,wave.pulses.drop(292))
        assertEquals(15500,wave.pulses[291])
        assertEquals(38000,wave.hz)
    }

    @Test fun rokuPostsSelectedKey() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(200))
            val network = Network(ctx)
            network.send(device("Roku").copy(endpoint="127.0.0.1:${server.port}"), "Select","")
            val req = server.takeRequest(2,TimeUnit.SECONDS)!!
            assertEquals("POST",req.method)
            assertEquals("/keypress/Select",req.path)
            network.close()
        }
    }

    @Test fun samsungWaitsForApprovalAndSendsKey() = runBlocking {
        val msgs = LinkedBlockingQueue<String>()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().withWebSocketUpgrade(object: WebSocketListener() {
                override fun onOpen(webSocket: WebSocket,response: Response) {
                    webSocket.send("""{"event":"ms.channel.connect","data":{}}""")
                }
                override fun onMessage(webSocket: WebSocket,text: String) {msgs.add(text)}
            }))
            val net = Network(ctx)
            try {
                net.send(device("Samsung").copy(endpoint="127.0.0.1:${server.port}"),"KEY_HOME","")
                val m = JSONObject(msgs.poll(3,TimeUnit.SECONDS)!!)
                assertEquals("ms.remote.control",m.getString("method"))
                assertEquals("KEY_HOME",m.getJSONObject("params").getString("DataOfCmd"))
            } finally {net.close()}
        }
    }

    @Test fun lgRegistersAndSendsVolumeCommand() = runBlocking {
        val received = LinkedBlockingQueue<JSONObject>()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().withWebSocketUpgrade(object: WebSocketListener() {
                override fun onMessage(webSocket: WebSocket,text: String) {
                    val request = JSONObject(text)
                    received.add(request)
                    val registering = request.getString("type") == "register"
                    webSocket.send(obj("id" to request.getString("id"),
                        "type" to if (registering) "registered" else "response",
                        "payload" to if (registering) obj("client-key" to "simulated-key") else obj("returnValue" to true)).toString())
                }
            }))
            val net = Network(ctx)
            try {
                net.send(device("LG webOS").copy(endpoint="127.0.0.1:${server.port}"),"audio/volumeUp","")
                assertEquals("register",received.take().getString("type"))
                assertEquals("ssap://audio/volumeUp",received.take().getString("uri"))
                assertEquals("simulated-key",ctx.getSharedPreferences("pairing",0).getString("lg-1",null))
            } finally {net.close()}
        }
    }

    @Test fun mqttPublishesOnToSelectedTopic() = runBlocking {
        java.net.ServerSocket(0,1,java.net.InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5000
            val result = async(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = java.io.DataInputStream(socket.getInputStream())
                    val out = socket.getOutputStream()
                    fun packet(type: Int): java.io.DataInputStream {
                        assertEquals(type,input.readUnsignedByte())
                        val size = input.readUnsignedByte()
                        require(size < 128)
                        return java.io.DataInputStream(ByteArray(size).also(input::readFully).inputStream())
                    }
                    packet(0x10)
                    out.write(byteArrayOf(0x20,2,0,0))
                    val publish = packet(0x32)
                    val topic = publish.readUTF()
                    val id = publish.readUnsignedShort()
                    val body = String(publish.readBytes())
                    out.write(byteArrayOf(0x40,2,(id shr 8).toByte(),id.toByte()))
                    packet(0xe0)
                    topic to body
                }
            }
            Network(ctx).use { it.send(device("MQTT").copy(endpoint="tcp://127.0.0.1:${server.localPort}", topic="desk/light"),"ON","") }
            assertEquals("desk/light" to "ON",result.await())
        }
    }

    @Test fun everyCatalogueCommandEncodesWithinEmitterLimit() {
        val store = Store(ctx)
        try {
            store.catalog.openHelper.readableDatabase.query("SELECT profile,name,protocol,hz,address,command,raw FROM Signal").use { cursor ->
                assertEquals(17585,cursor.count)
                while (cursor.moveToNext()) {
                    val s = Signal(cursor.getString(0),cursor.getString(1),cursor.getString(2),
                        cursor.getInt(3),cursor.getLong(4),cursor.getLong(5),cursor.getString(6))
                    val wave = Infrared.wave(s,false)
                    assertTrue(s.profile,wave.hz > 0 && wave.pulses.all { it > 0 } && wave.pulses.sum() < 2_000_000)
                }
            }
        } finally { store.home.close(); store.catalog.close() }
    }
}
