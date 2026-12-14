package dev.omnibeam

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.net.URI

private fun validHost(value: String): Boolean {
    if (value.matches(Regex("[0-9.]+"))) {
        val octets = value.split('.')
        return octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }
    }
    return value.length in 1..253 && value.split('.').all {
        it.matches(Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?"))
    }
}
@Composable fun Field(value: String, name: String, change: (String) -> Unit) {
    OutlinedTextField(value,change,modifier = Modifier.fillMaxWidth(),label = { Text(name) },singleLine = true)
}
@Composable fun AddScreen(store: Store, saved: (Long) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by rememberSaveable { mutableStateOf("Roku") }
    var host by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var profile by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var room by rememberSaveable { mutableStateOf("Living room") }
    var topic by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val found = remember { mutableStateListOf<Found>() }
    var menu by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(query,kind,profile) {
        results = if (kind == "Infrared" && profile.isEmpty()) store.catalog.library().search(query.trim()) else emptyList()
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Title("Add remote")
        Label("Local Wi-Fi")
        OutlinedButton(enabled = !scanning,onClick = {
            scanning = true; error = ""; found.clear()
            scope.launch {
                try {
                    discover(ctx) { item ->
                        if (found.none { it.host == item.host && it.kind == item.kind }) found.add(item)
                    }
                    if (found.isEmpty()) error = "No compatible devices found. Enter the address manually."
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.localizedMessage ?: "Discovery failed" }
                finally { scanning = false }
            }
        }) { Text(if (scanning) "Looking for devices…" else "Discover devices") }
        for (item in found) OutlinedCard(onClick = {
            kind=item.kind; host=item.host; name=item.name; error=""
        },modifier = Modifier.fillMaxWidth()) { Text("${item.name}   ·   ${item.host}",Modifier.padding(14.dp)) }
        Label("Device setup")
        Box {
            OutlinedButton(onClick = {menu=true}) {Text("$kind   ▾")}
            DropdownMenu(expanded = menu,onDismissRequest = {menu=false}) {
                (networkTypes + listOf("Infrared","AC")).forEach { type ->
                    DropdownMenuItem(text={Text(type)},onClick={
                        kind=type; host=""; name=""; profile=""; error=""; menu=false
                    })
                }
            }
        }
        when (kind) {
            "Infrared" -> if (profile.isEmpty()) {
                Field(query,"Search brand or remote model") { query=it }
                Text("Choose the matching remote profile",style=MaterialTheme.typography.labelMedium)
                for (p in results.take(12)) TextButton(onClick={
                    profile=p; name=p.substringAfterLast('/').replace('_',' ')
                }) {Text(p.replace('_',' '))}
                if (results.size > 12) Text("Refine your search for more models.")
                if (results.isEmpty()) Text("No matching profiles")
            } else OutlinedButton(onClick={profile=""}) {Text("$profile   ·   Change")}
            "AC" -> Text("Mitsubishi Electric 144-bit IR · 16–31°C. Check your model’s protocol before adding.")
            "MQTT" -> {
                Field(host,"Broker URI (tcp:// or ssl://)") {host=it}
                Field(topic,"Command topic") {topic=it}
                Field(user,"Broker username (optional)") {user=it}
                Text("Publishes ON and OFF at QoS 1.",style=MaterialTheme.typography.bodySmall)
            }
            else -> Field(host,"TV IP address or hostname") {host=it}
        }
        Field(name,"Remote name") {name=it}
        Field(room,"Room") {room=it}
        if (error.isNotBlank()) Text(error)
        Button(enabled = !saving && name.isNotBlank() && room.isNotBlank(),onClick = {
            val endpoint = when(kind) { "Infrared" -> profile; "AC" -> "Mitsubishi 144"; else -> host.trim() }
            val valid = when(kind) {
                "AC" -> true
                "Infrared" -> profile.isNotBlank()
                "MQTT" -> runCatching {
                    val uri = URI(endpoint)
                    uri.scheme in listOf("tcp","ssl") && uri.host != null && uri.userInfo == null &&
                        uri.fragment == null && uri.query == null && uri.path.isNullOrEmpty() &&
                        (uri.port == -1 || uri.port in 1..65535) && topic.isNotBlank() && topic.none { it in "+#\n\u0000" }
                }.getOrDefault(false)
                "Google TV" -> validHost(endpoint)
                else -> validHost(endpoint.substringBefore(':')) &&
                    (':' !in endpoint || endpoint.substringAfter(':').toIntOrNull() in 1..65535)
            }
            if (!valid) error = when(kind) {
                "Infrared" -> "Choose an infrared profile"
                "MQTT" -> "Enter a broker URI and a publish topic without wildcards"
                else -> "Enter a valid IPv4 address or hostname"
            } else {
                saving = true
                scope.launch {
                    try {
                        val config = topic.trim() + if(user.isBlank()) "" else "\n${user.trim()}"
                        saved(store.home.remotes().add(Device(name=name.trim(),room=room.trim(),kind=kind,endpoint=endpoint,
                            topic=if(kind=="MQTT") config else "")))
                    } catch (e: Exception) { error = e.localizedMessage ?: "Could not save remote" }
                    finally { saving=false }
                }
            }
        }) {Text("Save remote")}
    }
}
