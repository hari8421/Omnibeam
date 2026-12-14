package dev.omnibeam

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = (application as OmnibeamApplication).store
        setContent { MaterialTheme(colorScheme = colors) { HomeScreen(store) } }
    }
}
private val colors = lightColorScheme(primary = Color(0xff284e3c), onPrimary = Color.White,
    background = Color(0xfff5f5ed), surface = Color(0xfff5f5ed), surfaceVariant = Color(0xffe4e9db),
    primaryContainer = Color(0xffd2edab), onPrimaryContainer = Color(0xff203521))
val forest = Color(0xff1a382e)
val lime = Color(0xffcef299)
val networkTypes = listOf("Roku","Samsung","LG webOS","Google TV","MQTT")

@Composable fun Title(text: String) {
    Text(text, fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1.5).sp)
}
@Composable fun Label(text: String) {
    Text(text.uppercase(),fontSize = 12.sp, fontWeight = FontWeight.Bold,letterSpacing = 1.5.sp)
}
@Composable fun HomeScreen(store: Store) {
    val ctx = LocalContext.current
    val remotes by store.home.remotes().all().collectAsState(emptyList())
    var selected by rememberSaveable { mutableLongStateOf(0) }
    var adding by rememberSaveable { mutableStateOf(false) }
    val current = remotes.find { it.id == selected }
    BackHandler(adding || current != null) { adding = false; selected = 0 }
    Surface(Modifier.fillMaxSize(),color = colors.background) {
        Column(Modifier.systemBarsPadding().imePadding().fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("◉  Omnibeam",fontSize = 22.sp,fontWeight = FontWeight.Bold,color = forest)
                if (adding || current != null) TextButton(onClick = { adding = false; selected = 0 }) { Text("My remotes") }
            }
            when {
                adding -> AddScreen(store) { selected = it; adding = false }
                current != null -> key(current.id) { RemoteScreen(store,current) { selected = 0 } }
                else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(color = forest,contentColor = Color.White,shape = RoundedCornerShape(28.dp)) {
                        Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("REMOTE LIBRARY",color = lime,fontSize = 12.sp,letterSpacing = 2.sp)
                            Title("My remotes")
                            Text(if (remotes.isEmpty()) "Add your first TV, air conditioner, or smart device." else
                                "${remotes.size} saved  ·  ${remotes.map { it.room }.distinct().size} rooms")
                            Button(onClick = { adding = true },colors = ButtonDefaults.buttonColors(containerColor = lime,contentColor = forest)) { Text("＋  Add remote") }
                        }
                    }
                    for ((room, devices) in remotes.groupBy { it.room }) {
                        Label(room)
                        devices.forEach { d ->
                            OutlinedCard(onClick = { selected = d.id },modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth().padding(18.dp),horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f)) { Text(d.name,fontWeight = FontWeight.Bold); Text(d.kind,style = MaterialTheme.typography.bodySmall) }
                                    Text("›",fontSize = 22.sp)
                                }
                            }
                        }
                    }
                    if (remotes.isEmpty()) {
                        Label("Available connections")
                        Text("Wi-Fi   ·   Smart TVs and MQTT devices")
                        Text(if (remember { Transmitter(ctx).hasEmitter() }) "Infrared   ·   Phone emitter detected" else "Infrared   ·   USB emitter required on this phone")
                    }
                }
            }
        }
    }
}

data class Control(val label: String, val key: String)
fun controls(json: JSONObject, kind: String): List<List<Control?>> {
    val rows = json.getJSONArray(kind)
    return List(rows.length()) { i ->
        val row = rows.getJSONArray(i)
        List(row.length()) { j -> row.optJSONArray(j)?.let { Control(it.getString(0),it.getString(1)) } }
    }
}
fun adjust(d: Device, key: String) = when (key) {
    "power" -> d.copy(power = !d.power)
    "up" -> d.copy(temp = (d.temp + 1).coerceAtMost(31))
    "down" -> d.copy(temp = (d.temp - 1).coerceAtLeast(16))
    "mode" -> d.copy(mode = (d.mode + 1) % Infrared.modes.size)
    "fan" -> d.copy(fan = (d.fan + 1) % Infrared.fans.size)
    "swing" -> d.copy(swing = !d.swing)
    else -> error("Unknown climate control")
}

@Composable fun RemoteScreen(store: Store,d: Device, removed: () -> Unit) {
    val ctx = LocalContext.current
    val net = remember { Network(ctx.applicationContext) }
    val ir = remember { Transmitter(ctx) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) { onDispose { net.close() } }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var toggle by remember { mutableStateOf(false) }
    var entering by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var editedName by remember(d.name) { mutableStateOf(d.name) }
    var editedRoom by remember(d.room) { mutableStateOf(d.room) }
    var pinFirst by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf(false) }
    val json = remember { JSONObject(ctx.assets.open("layouts.json").bufferedReader().use { it.readText() }) }
    var rows by remember { mutableStateOf(emptyList<List<Control?>>()) }
    LaunchedEffect(d.kind,d.endpoint) {
        rows = if (d.kind == "Infrared") store.catalog.library().keys(d.endpoint)
            .map { Control(it.replace('_',' '),it) }.chunked(3) else controls(json,d.kind)
    }
    fun action(progress: String, work: suspend () -> String) {
        if (busy) return
        busy = true; note = progress
        scope.launch {
            try { note = work() }
            catch (e: TimeoutCancellationException) { note = "Connection timed out. Check the TV and retry." }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { note = e.localizedMessage ?: "Command failed" }
            finally { busy = false }
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Label(d.room)
        Title(d.name)
        Surface(shape = RoundedCornerShape(20.dp),color = forest,contentColor = Color.White) {
            Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (d.kind == "AC") "MITSUBISHI • 144-BIT" else d.kind.uppercase(),color = lime,letterSpacing = 1.sp)
                if (d.kind == "AC") {
                    Title("${d.temp}°C   ${if (d.power) "On" else "Off"}")
                    Text("${Infrared.modes[d.mode]}   ·   Fan ${Infrared.fans[d.fan]}   ·   Swing ${if (d.swing) "on" else "off"}")
                    Text("Last remote setting",style = MaterialTheme.typography.labelSmall)
                } else Text(d.endpoint.replace('_',' '))
            }
        }
        if (d.kind == "Google TV") {
            if (entering) OutlinedTextField(pin,{ pin = it.take(6) },label = { Text("Code on TV") },singleLine = true)
            OutlinedButton(enabled = !busy && (!entering || pin.length == 6),onClick = {
                if (entering) action("Checking code…") {
                    try { withContext(Dispatchers.IO) { net.android.finish(d,pin) }; "Paired with TV" }
                    finally { entering = false; pin = "" }
                } else action("Requesting pairing code…") {
                    withContext(Dispatchers.IO) { net.android.begin(d) }; entering = true; "Enter the code displayed on the TV"
                }
            }) { Text(if (entering) "Confirm code" else if (net.android.paired(d)) "Pair again" else "Pair TV") }
        }
        if (d.kind == "MQTT" && '\n' in d.topic) OutlinedTextField(password,{password=it},label = {Text("Broker password")},singleLine=true,visualTransformation=PasswordVisualTransformation())
        if (note.isNotBlank()) Text(note,color = forest)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        for (row in rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { c ->
                    if (c == null) Spacer(Modifier.weight(1f))
                    else FilledTonalButton(modifier = Modifier.weight(1f).heightIn(min=54.dp),shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(5.dp),enabled = !busy && !entering &&
                            (d.kind != "Google TV" || net.android.paired(d)) && !(d.kind == "AC" && ((c.key == "down" && d.temp == 16) || (c.key == "up" && d.temp == 31))),
                        onClick = { action(if (d.kind in listOf("Samsung","LG webOS")) "Connecting… approve Omnibeam on the TV if asked." else "Sending…") {
                            when(d.kind) {
                                "AC" -> {
                                    val next = adjust(d,c.key)
                                    withContext(Dispatchers.IO) { ir.send(Infrared.climate(next)) }
                                    store.home.remotes().update(next)
                                }
                                "Infrared" -> {
                                    val signal = store.catalog.library().signal(d.endpoint,c.key)
                                    withContext(Dispatchers.IO) { ir.send(Infrared.wave(signal,toggle)) }
                                    toggle = !toggle
                                }
                                else -> net.send(d,c.key,password)
                            }
                            "Sent · ${c.label}"
                        } }) { Text(c.label) }
                }
            }
        }
        TextButton(onClick = { editedName=d.name; editedRoom=d.room; pinFirst=false; editing=true },enabled=!busy) { Text("Edit remote") }
        TextButton(onClick = {forget=true},enabled=!busy) { Text("Remove remote") }
    }
    if (editing) AlertDialog(onDismissRequest={editing=false},title={Text("Edit remote")},text={
        Column {
            Field(editedName,"Remote name") { editedName=it }
            Field(editedRoom,"Room") { editedRoom=it }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Checkbox(pinFirst,{pinFirst=it})
                Text("Show first in room")
            }
        }
    },confirmButton={ TextButton(enabled=editedName.isNotBlank() && editedRoom.isNotBlank(),onClick={
        action("Saving…") {
            store.home.remotes().edit(d.id,editedName.trim(),editedRoom.trim())
            if (pinFirst) store.home.remotes().firstInRoom(d.id,editedRoom.trim())
            editing=false
            "Remote updated"
        }
    }) { Text("Save") } },dismissButton={TextButton(onClick={editing=false}) { Text("Cancel") }})
    if (forget) AlertDialog(onDismissRequest={forget=false},title={Text("Remove ${d.name}?")},confirmButton={
        TextButton(onClick={scope.launch {store.home.remotes().remove(d); removed()} }) {Text("Remove")}
    },dismissButton={TextButton(onClick={forget=false}) {Text("Cancel")}})
}
