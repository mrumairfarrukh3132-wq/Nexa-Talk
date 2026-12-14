package com.nexatalk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val Ink = Color(0xFF0D0D18)
private val Panel = Color(0xFF191927)
private val Purple = Color(0xFF9565FF)
private val Coral = Color(0xFFFF526B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexaTalkApp() }
    }
}

data class ChatLine(val sender: String, val message: String)

private fun loadMessages(context: Context): List<ChatLine> {
    return try {
        val raw = context.getSharedPreferences("nexa_talk", Context.MODE_PRIVATE)
            .getString("chat_history", "[]") ?: "[]"
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ChatLine(item.optString("sender"), item.optString("message"))
        }
    } catch (_: Exception) { emptyList() }
}

private fun saveMessages(context: Context, messages: List<ChatLine>) {
    val array = JSONArray()
    messages.takeLast(300).forEach { line ->
        array.put(JSONObject().put("sender", line.sender).put("message", line.message))
    }
    context.getSharedPreferences("nexa_talk", Context.MODE_PRIVATE)
        .edit().putString("chat_history", array.toString()).apply()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexaTalkApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var connected by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Not connected") }
    var draft by remember { mutableStateOf("") }
    val messages = remember { mutableStateListOf<ChatLine>().apply { addAll(loadMessages(context)) } }
    var engine by remember { mutableStateOf<LocalTalkEngine?>(null) }
    var permissionGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionGranted = it }

    LaunchedEffect(messages.size) { saveMessages(context, messages.toList()) }

    fun connect() {
        if (engine != null) return
        val local = LocalTalkEngine(context, { sender, message ->
            messages.add(ChatLine(sender, message))
        }, { status = it })
        engine = local
        connected = true
        local.start()
    }

    DisposableEffect(Unit) {
        onDispose {
            engine?.stop()
            engine = null
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Ink, surface = Panel, primary = Purple, secondary = Coral, onBackground = Color.White, onSurface = Color.White)) {
        Scaffold(containerColor = Ink, bottomBar = {
            NavigationBar(containerColor = Panel) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Groups, null) }, label = { Text("Talk") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Chat, null) }, label = { Text("Chats") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Ink, Color(0xFF211638)))).padding(padding).padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text("NEXA TALK", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Spacer(Modifier.height(6.dp))
                Text(when(tab) { 0 -> "Talk together."; 1 -> "Your messages."; else -> "Connection settings." }, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(18.dp))
                when(tab) {
                    0 -> {
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text("LOCAL NETWORK", color = Purple, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.sp)
                                    Text(status, color = Color.White, fontSize = 13.sp)
                                }
                                Button(onClick = {
                                    if (connected) { engine?.stop(); engine = null; connected = false }
                                    else connect()
                                }, colors = ButtonDefaults.buttonColors(containerColor = if (connected) Coral else Purple)) {
                                    Text(if (connected) "Disconnect" else "Connect")
                                }
                            }
                        }
                        Spacer(Modifier.height(30.dp))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(226.dp).background(Purple.copy(alpha = .13f), CircleShape), contentAlignment = Alignment.Center) {
                                Box(
                                    Modifier.size(172.dp).background(Coral, CircleShape)
                                        .pointerInput(connected, permissionGranted) {
                                            detectTapGestures(onPress = {
                                                if (!connected) {
                                                    status = "Connect to the same Wi-Fi or hotspot first"
                                                } else if (!permissionGranted) {
                                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                } else {
                                                    engine?.startTalking()
                                                    tryAwaitRelease()
                                                    engine?.stopTalking()
                                                }
                                            })
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(Icons.Default.Mic, null, tint = Color.White, modifier = Modifier.size(32.dp))
                                        Text("HOLD TO TALK", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Black)
                                        Text("Release to stop", color = Color.White, fontSize = 10.sp)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text("Press and hold the TALK circle while speaking. Audio stops when you release it.", color = Color.LightGray, fontSize = 12.sp)
                        Spacer(Modifier.height(16.dp))
                        Text("HOW TO CONNECT", color = Purple, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("Connect all phones to the same Wi-Fi router or one phone's hotspot. Open Nexa Talk on each phone and tap Connect.", color = Color.LightGray, fontSize = 12.sp)
                    }
                    1 -> {
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(messages) { item ->
                                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                        Text(item.sender, color = Purple, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                        Text(item.message, color = Color.White, fontSize = 14.sp)
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Write a message") }, singleLine = true)
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = {
                                if (!connected) connect()
                                engine?.sendText(draft)
                                draft = ""
                            }, enabled = draft.isNotBlank()) { Text("Send") }
                        }
                    }
                    else -> {
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Nexa Talk 0.2.0", color = Color.White, fontWeight = FontWeight.Bold)
                                Text("Offline-first local Wi-Fi and hotspot voice/text.", color = Color.LightGray, fontSize = 13.sp)
                                Text("Chat history is saved on this phone (last 300 messages).", color = Color.LightGray, fontSize = 13.sp)
                                Text("No Firebase or paid API required for local mode.", color = Color.LightGray, fontSize = 13.sp)
                                Text("Cross-internet calling, Bluetooth and Wi-Fi Direct still need separate transports/server infrastructure.", color = Coral, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
