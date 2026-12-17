package com.smith.bot

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import org.json.*
import java.net.HttpURLConnection
import java.net.URL

private val Teal = Color(0xFF5EEAD4)
private val Scheme = darkColorScheme(
    primary = Teal, onPrimary = Color(0xFF00201C), primaryContainer = Color(0xFF0F3D38), onPrimaryContainer = Color(0xFFB8F5EC),
    background = Color(0xFF0B0F14), onBackground = Color(0xFFE6EDF3), surface = Color(0xFF131A22), onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF1B2530), onSurfaceVariant = Color(0xFF9FB0C0), error = Color(0xFFFF7B72), outline = Color(0xFF2A3644)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Api.ctx = applicationContext
        setContent { MaterialTheme(colorScheme = Scheme) { App() } }
    }
}

fun JSONObject.str(k: String) = if (!has(k) || isNull(k)) "" else getString(k)

object Api {
    lateinit var ctx: Context
    private val p get() = ctx.getSharedPreferences("smithbot", 0)
    var url: String
        get() = p.getString("url", "") ?: ""
        set(v) { p.edit().putString("url", v.trim().trimEnd('/')).apply() }
    var token: String
        get() = p.getString("token", "") ?: ""
        set(v) { p.edit().putString("token", v.trim()).apply() }

    suspend fun call(method: String, path: String, body: String? = null): String = withContext(Dispatchers.IO) {
        val c = URL(url + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.setRequestProperty("X-Token", token)
        c.connectTimeout = 15000; c.readTimeout = 60000
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val txt = (if (code < 400) c.inputStream else c.errorStream).bufferedReader().readText()
        if (code >= 400) throw Exception("HTTP $code") else txt
    }
}

fun ago(ts: Double): String {
    val m = ((System.currentTimeMillis() / 1000 - ts) / 60).toLong()
    return when { m < 1 -> "now"; m < 60 -> "${m}m"; m < 1440 -> "${m / 60}h"; else -> "${m / 1440}d" }
}

@Composable
fun Pill(text: String, bg: Color, fg: Color) {
    Surface(shape = RoundedCornerShape(50), color = bg) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Bubble(text: String, mine: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (mine) 18.dp else 4.dp, bottomEnd = if (mine) 4.dp else 18.dp),
            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 300.dp)
        ) { Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), fontSize = 15.sp) }
    }
}

@Composable
fun App() {
    var tab by remember { mutableStateOf(0) }
    var chatCall by remember { mutableStateOf<Int?>(null) }
    var online by remember { mutableStateOf<Boolean?>(null) }
    val pending = remember { mutableStateMapOf<String, String>() }
    val tabs = listOf<Pair<String, ImageVector>>("Calls" to Icons.Default.Call, "Chat" to Icons.Default.Chat, "Approve" to Icons.Default.CheckCircle, "Setup" to Icons.Default.Settings)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("SmithBot", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                val (label, c) = when (online) { true -> "Online" to Teal; false -> "Offline" to MaterialTheme.colorScheme.error; else -> "…" to Color.Gray }
                Box(Modifier.size(8.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(6.dp)); Text(label, fontSize = 13.sp, color = c)
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                tabs.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, label = { Text(label) }, icon = {
                        if (i == 2 && pending.isNotEmpty()) BadgedBox(badge = { Badge { Text("${pending.size}") } }) { Icon(icon, label) } else Icon(icon, label)
                    })
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).padding(horizontal = 16.dp)) {
            when (tab) {
                0 -> Calls({ online = it }) { chatCall = it; tab = 1 }
                1 -> Chat(chatCall, pending)
                2 -> Approve(pending)
                else -> Setup { online = it }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Calls(onStatus: (Boolean) -> Unit, onChat: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(JSONArray()) }
    var loading by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<JSONObject?>(null) }
    fun load() = scope.launch {
        loading = true
        try { list = JSONArray(Api.call("GET", "/calls")); onStatus(true) } catch (e: Exception) { onStatus(false) }
        loading = false
    }
    LaunchedEffect(Unit) { load() }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent calls", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            IconButton(onClick = { load() }) { Icon(Icons.Default.Refresh, "Refresh") }
        }
        if (list.length() == 0 && !loading) Text("No calls yet. Calls answered by SmithBot appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items((0 until list.length()).map { list.getJSONObject(it) }) { c ->
                val sum = c.str("summary")
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().clickable {
                        scope.launch { try { detail = JSONObject(Api.call("GET", "/calls/${c.getInt("id")}")) } catch (e: Exception) { onStatus(false) } }
                    }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.str("number").ifBlank { "Unknown" }, fontWeight = FontWeight.SemiBold)
                            Text(sum.ifBlank { "Summarizing…" }, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (sum.contains("Spam: yes", true)) Pill("Spam", Color(0x33FF7B72), Color(0xFFFF7B72))
                                Regex("Urgency: ?(\\d)").find(sum)?.let { Pill("Urgency ${it.groupValues[1]}", Color(0x33FBBF24), Color(0xFFFBBF24)) }
                            }
                        }
                        Text(ago(c.optDouble("started", 0.0)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    detail?.let { d ->
        ModalBottomSheet(onDismissRequest = { detail = null }, containerColor = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
                Text(d.str("number"), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(d.str("summary"), Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                d.str("transcript").lines().filter { it.isNotBlank() }.forEach { l ->
                    val mine = l.startsWith("SmithBot:")
                    Bubble(l.substringAfter(": "), mine)
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = { onChat(d.getInt("id")); detail = null }, Modifier.fillMaxWidth()) { Text("Chat about this call") }
            }
        }
    }
}

data class Msg(val mine: Boolean, val text: String)

@Composable
fun Chat(callId: Int?, pending: MutableMap<String, String>) {
    val scope = rememberCoroutineScope()
    val msgs = remember { mutableStateListOf<Msg>() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val state = rememberLazyListState()
    LaunchedEffect(msgs.size, busy) { if (msgs.isNotEmpty()) state.animateScrollToItem(msgs.size - 1 + (if (busy) 1 else 0)) }
    fun send(m: String) {
        if (m.isBlank() || busy) return
        input = ""; busy = true
        val hist = JSONArray()
        msgs.forEach { hist.put(JSONObject().put("role", if (it.mine) "user" else "model").put("text", it.text)) }
        msgs.add(Msg(true, m))
        scope.launch {
            try {
                val body = JSONObject().put("message", m).put("history", hist)
                if (callId != null) body.put("call_id", callId)
                val r = JSONObject(Api.call("POST", "/chat", body.toString()))
                msgs.add(Msg(false, r.str("reply").ifBlank { "Done." }))
                val p = r.getJSONObject("pending")
                pending.clear(); p.keys().forEach { k -> pending[k] = p.getJSONObject(k).toString() }
            } catch (e: Exception) { msgs.add(Msg(false, "Couldn't reach the server (${e.message}).")) }
            busy = false
        }
    }
    Column {
        if (callId != null) Pill("Discussing call #$callId", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        LazyColumn(Modifier.weight(1f).padding(top = 8.dp), state = state) {
            if (msgs.isEmpty()) item {
                Text("Ask me about your calls or tell me how to handle them.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                listOf("Which calls should I answer myself?", "Reject calls that look like spam", "Make a persona for delivery drivers").forEach {
                    SuggestionChip(onClick = { send(it) }, label = { Text(it) }, modifier = Modifier.padding(end = 6.dp))
                }
            }
            items(msgs) { Bubble(it.text, it.mine) }
            if (busy) item { Text("SmithBot is thinking…", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(8.dp)) }
        }
        Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), shape = RoundedCornerShape(24.dp), maxLines = 4, placeholder = { Text("Message SmithBot") })
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { send(input) }, enabled = !busy && input.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
        }
    }
}

@Composable
fun Approve(pending: MutableMap<String, String>) {
    val scope = rememberCoroutineScope()
    var err by remember { mutableStateOf("") }
    fun decide(id: String, ok: Boolean) = scope.launch {
        try { Api.call("POST", "/approve/$id?ok=$ok"); pending.remove(id); err = "" } catch (e: Exception) { err = "Failed: ${e.message}" }
    }
    Column {
        Text("Waiting for your approval", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        if (pending.isEmpty()) Text("Nothing pending. Changes the AI suggests in Chat show up here.", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (err.isNotBlank()) Text(err, color = MaterialTheme.colorScheme.error)
        LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(pending.entries.toList()) { (id, raw) ->
                val a = JSONObject(raw)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        if (a.str("kind") == "rule") {
                            Text("New call rule", fontWeight = FontWeight.SemiBold)
                            Text("Calls from ${a.str("pattern")} → ${a.str("action").uppercase()} (persona: ${a.str("persona")})", Modifier.padding(top = 4.dp))
                        } else {
                            Text("Persona “${a.str("name")}”", fontWeight = FontWeight.SemiBold)
                            Text(a.str("prompt"), Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { decide(id, true) }) { Text("Approve") }
                            OutlinedButton(onClick = { decide(id, false) }) { Text("Reject") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Setup(onStatus: (Boolean) -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(Api.url) }
    var tok by remember { mutableStateOf(Api.token) }
    var note by remember { mutableStateOf("") }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var personaDlg by remember { mutableStateOf<Pair<String, String>?>(null) }
    var ruleDlg by remember { mutableStateOf(false) }
    fun load() = scope.launch {
        try { data = JSONObject(Api.call("GET", "/setup")); note = "Connected"; onStatus(true) } catch (e: Exception) { note = "Can't connect: ${e.message}"; onStatus(false) }
    }
    LaunchedEffect(Unit) { if (Api.url.isNotBlank()) load() }
    val cardColors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = cardColors, shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connection", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Server URL (https)") }, singleLine = true)
                OutlinedTextField(tok, { tok = it }, Modifier.fillMaxWidth(), label = { Text("Token") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { Api.url = url; Api.token = tok; load() }) { Text("Save & test") }
                    Spacer(Modifier.width(10.dp)); Text(note, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Personas", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { personaDlg = "" to "" }) { Icon(Icons.Default.Add, null); Text("New") }
        }
        val ps = data?.optJSONArray("personas") ?: JSONArray()
        for (i in 0 until ps.length()) {
            val p = ps.getJSONObject(i)
            Card(colors = cardColors, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.str("name"), fontWeight = FontWeight.SemiBold)
                        Text(p.str("prompt"), maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { personaDlg = p.str("name") to p.str("prompt") }) { Icon(Icons.Default.Edit, "Edit") }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Call rules", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { ruleDlg = true }) { Icon(Icons.Default.Add, null); Text("New") }
        }
        val rs = data?.optJSONArray("rules") ?: JSONArray()
        for (i in 0 until rs.length()) {
            val r = rs.getJSONObject(i)
            Card(colors = cardColors, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (r.str("pattern") == "*") "Everyone else" else r.str("pattern"), fontWeight = FontWeight.SemiBold)
                        Text("${r.str("action").uppercase()} · ${r.str("persona")}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (r.str("pattern") != "*") IconButton(onClick = {
                        scope.launch { try { Api.call("POST", "/rule/delete", JSONObject().put("pattern", r.str("pattern")).toString()); load() } catch (e: Exception) { note = "Failed" } }
                    }) { Icon(Icons.Default.Delete, "Delete") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    personaDlg?.let { (n0, p0) ->
        var n by remember { mutableStateOf(n0) }; var p by remember { mutableStateOf(p0) }
        AlertDialog(onDismissRequest = { personaDlg = null }, title = { Text(if (n0.isBlank()) "New persona" else "Edit persona") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(n, { n = it }, label = { Text("Name") }, singleLine = true, enabled = n0.isBlank())
                OutlinedTextField(p, { p = it }, label = { Text("How should the AI answer?") }, minLines = 4)
            } },
            confirmButton = { TextButton(onClick = {
                scope.launch { try { Api.call("POST", "/persona", JSONObject().put("name", n.trim()).put("prompt", p).toString()); load() } catch (e: Exception) { note = "Failed" } }
                personaDlg = null
            }, enabled = n.isNotBlank() && p.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { personaDlg = null }) { Text("Cancel") } })
    }
    if (ruleDlg) {
        var pat by remember { mutableStateOf("") }; var act by remember { mutableStateOf("ai") }; var per by remember { mutableStateOf("default") }
        AlertDialog(onDismissRequest = { ruleDlg = false }, title = { Text("New call rule") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pat, { pat = it }, label = { Text("Number or prefix (+91140…)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("ai", "reject", "forward").forEach { FilterChip(selected = act == it, onClick = { act = it }, label = { Text(it) }) }
                }
                if (act == "ai") OutlinedTextField(per, { per = it }, label = { Text("Persona name") }, singleLine = true)
            } },
            confirmButton = { TextButton(onClick = {
                scope.launch { try { Api.call("POST", "/rule", JSONObject().put("pattern", pat.trim()).put("action", act).put("persona", per.trim()).toString()); load() } catch (e: Exception) { note = "Failed" } }
                ruleDlg = false
            }, enabled = pat.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { ruleDlg = false }) { Text("Cancel") } })
    }
}
