package com.nexatalk

import android.Manifest
import android.content.Context
import android.content.Intent
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import android.content.pm.PackageManager
import android.media.AudioManager
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

private val Ink = Color(0xFF0D0D18)
private val Panel = Color(0xFF191927)
private val Purple = Color(0xFF9565FF)
private val Coral = Color(0xFFFF526B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel("private_messages", "Private messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Notifications for new private Nexa Talk messages"
                enableVibration(true)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        setContent { NexaTalkApp() }
    }
}

private fun showPrivateMessageNotification(context: Context, sender: String, message: String) {
    if (Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val pending = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val notification = NotificationCompat.Builder(context, "private_messages")
        .setSmallIcon(android.R.drawable.sym_action_chat)
        .setContentTitle("New message from $sender")
        .setContentText(message)
        .setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(pending)
        .build()
    NotificationManagerCompat.from(context).notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
}

data class ChatLine(val sender: String, val target: String, val message: String, val imagePath: String? = null)

private fun loadMessages(context: Context): List<ChatLine> = try {
    val raw = context.getSharedPreferences("nexa_talk", Context.MODE_PRIVATE).getString("chat_history", "[]") ?: "[]"
    val array = JSONArray(raw)
    (0 until array.length()).mapNotNull { i ->
        val item = array.optJSONObject(i) ?: return@mapNotNull null
        ChatLine(item.optString("sender"), item.optString("target", "*"), item.optString("message"), item.optString("imagePath").takeIf { it.isNotBlank() })
    }
} catch (_: Exception) { emptyList() }

private fun saveMessages(context: Context, messages: List<ChatLine>) {
    val array = JSONArray()
    messages.takeLast(500).forEach { line ->
        array.put(JSONObject().put("sender", line.sender).put("target", line.target).put("message", line.message).put("imagePath", line.imagePath ?: ""))
    }
    context.getSharedPreferences("nexa_talk", Context.MODE_PRIVATE).edit().putString("chat_history", array.toString()).apply()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexaTalkApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var connected by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Not connected") }
    var draft by remember { mutableStateOf("") }
    var imagePickerStatus by remember { mutableStateOf("") }
    var selectedTarget by remember { mutableStateOf("*") }
    var volume by remember { mutableFloatStateOf(0.8f) }
    var talkPressed by remember { mutableStateOf(false) }
    val peers = remember { mutableStateListOf<TalkPeer>() }
    val messages = remember { mutableStateListOf<ChatLine>().apply { addAll(loadMessages(context)) } }
    var engine by remember { mutableStateOf<LocalTalkEngine?>(null) }
    var permissionGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionGranted = it }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            try {
                val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                if (bitmap == null) imagePickerStatus = "Could not read this photo"
                else {
                    val scale = minOf(1f, 1600f / maxOf(bitmap.width, bitmap.height))
                    val resized = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
                    val file = java.io.File(context.cacheDir, "nexa_photo_" + System.currentTimeMillis() + ".jpg")
                    file.outputStream().use { resized.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                    if (resized !== bitmap) resized.recycle()
                    bitmap.recycle()
                    if (file.length() > 8L * 1024L * 1024L) imagePickerStatus = "Photo is too large (max 8 MB)"
                    else {
                        val activeEngine = engine
                        if (activeEngine == null || !connected) {
                            imagePickerStatus = "Pehle Connect karein, phir photo send karein"
                        } else {
                            activeEngine.sendImage(file, selectedTarget)
                            imagePickerStatus = "Sending photo…"
                        }
                    }
                }
            } catch (e: Exception) { imagePickerStatus = "Photo error: " + (e.localizedMessage ?: "unknown") }
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(messages.size) { saveMessages(context, messages.toList()) }

    fun connect() {
        if (engine != null) return
        val local = LocalTalkEngine(context,
            { sender, target, message, isPrivate ->
                messages.add(ChatLine(sender, target, message))
                if (isPrivate) showPrivateMessageNotification(context, peers.firstOrNull { it.id == sender }?.name ?: sender, message)
            },
            { found -> peers.clear(); peers.addAll(found) },
            { status = it },
            { sender, target, file -> messages.add(ChatLine(if (sender == "You") "You" else sender, if (sender == "You" || target == "*") target else sender, "", file.absolutePath)) })
        engine = local
        connected = true
        local.setSpeaker(true)
        local.setVolume(volume)
        local.start()
    }

    fun disconnect() {
        engine?.stop()
        engine = null
        connected = false
        peers.clear()
    }

    DisposableEffect(Unit) {
        onDispose { engine?.stop(); engine = null }
    }

    MaterialTheme(colorScheme = darkColorScheme(background = Ink, surface = Panel, primary = Purple, secondary = Coral, onBackground = Color.White, onSurface = Color.White)) {
        Scaffold(containerColor = Ink, bottomBar = {
            NavigationBar(containerColor = Color(0xFF12121F), tonalElevation = 12.dp) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Groups, null) }, label = { Text("Talk") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Groups, null) }, label = { Text("Devices") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Chat, null) }, label = { Text("Chats") })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF090912), Color(0xFF171326), Color(0xFF241638)))).padding(padding).padding(horizontal = 18.dp, vertical = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Box(Modifier.size(42.dp).background(Brush.linearGradient(listOf(Purple, Coral)), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Default.Groups, null, tint = Color.White, modifier = Modifier.size(23.dp)) }; Column { Text("NEXA TALK", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp); Text("Stay close. Talk freely.", color = Color(0xFFB7AEC9), fontSize = 10.sp) } }; Box(Modifier.background(if (connected) Color(0xFF153B32) else Color(0xFF30253D), RoundedCornerShape(50)).padding(horizontal = 11.dp, vertical = 7.dp)) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) { Box(Modifier.size(7.dp).background(if (connected) Color(0xFF56E0A2) else Color(0xFFFFB45C), CircleShape)); Text(if (connected) "ONLINE" else "OFFLINE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp) } } }
                Spacer(Modifier.height(5.dp))
                Text(when(tab) { 0 -> "Push to talk"; 1 -> "Your devices"; 2 -> "Your conversations"; else -> "Personalize Nexa" }, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                Text(when(tab) { 0 -> "Instant voice, right where you need it."; 1 -> "People sharing your local network."; 2 -> "Private and group messages."; else -> "Make your experience yours." }, color = Color(0xFFB7AEC9), fontSize = 12.sp)
                Spacer(Modifier.height(14.dp))
                Card(colors = CardDefaults.cardColors(containerColor = Color.Transparent), modifier = Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF30204B), Color(0xFF1B1B2D))), RoundedCornerShape(20.dp)), shape = RoundedCornerShape(20.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(if (connected) "LOCAL NETWORK" else "DISCONNECTED", color = Purple, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 1.sp)
                            Text(status, color = Color.White, fontSize = 12.sp)
                            Text("${peers.size} devices found", color = Color.LightGray, fontSize = 11.sp)
                        }
                        Button(onClick = { if (connected) disconnect() else connect() }, colors = ButtonDefaults.buttonColors(containerColor = if (connected) Coral else Purple)) {
                            Text(if (connected) "Disconnect" else "Connect")
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                when (tab) {
                    0 -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = selectedTarget == "*", onClick = { selectedTarget = "*" }, label = { Text("Group / Everyone") })
                            FilterChip(selected = selectedTarget != "*", onClick = { if (selectedTarget == "*") selectedTarget = peers.firstOrNull()?.id ?: "*" }, label = { Text("Private") })
                        }
                        if (selectedTarget != "*") {
                            Text("Private target: ${peers.firstOrNull { it.id == selectedTarget }?.name ?: selectedTarget}", color = Color.LightGray, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(22.dp))
                        val pulse by rememberInfiniteTransition(label = "talkPulse").animateFloat(
                            initialValue = 1f, targetValue = 1.13f,
                            animationSpec = infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                            label = "pulseScale"
                        )
                        val pressScale by animateFloatAsState(if (talkPressed) 0.94f else 1f, spring(dampingRatio = 0.48f), label = "pressScale")
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(258.dp).graphicsLayer {
                                scaleX = if (talkPressed) pulse else 1f
                                scaleY = if (talkPressed) pulse else 1f
                                alpha = if (talkPressed) 0.28f else 0.12f
                            }.background(Brush.linearGradient(listOf(Purple, Coral)), CircleShape))
                            Box(Modifier.size(218.dp).graphicsLayer {
                                scaleX = if (talkPressed) 1.08f else 1f
                                scaleY = if (talkPressed) 1.08f else 1f
                                alpha = if (talkPressed) 0.30f else 0.10f
                            }.background(Purple, CircleShape))
                            Box(
                                Modifier.size(178.dp).graphicsLayer { scaleX = pressScale; scaleY = pressScale }
                                    .background(Brush.linearGradient(if (talkPressed) listOf(Color(0xFFFF8A65), Color(0xFFFF3D81)) else listOf(Coral, Purple)), CircleShape)
                                    .pointerInput(connected, permissionGranted, selectedTarget) {
                                        detectTapGestures(onPress = {
                                            // Animate immediately on every press, even before a peer is discovered.
                                            talkPressed = true
                                            var voiceStarted = false
                                            try {
                                                when {
                                                    !connected -> status = "Connect first"
                                                    peers.isEmpty() -> status = "No other device found yet"
                                                    !permissionGranted -> permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                    else -> {
                                                        engine?.startTalking(selectedTarget)
                                                        voiceStarted = true
                                                    }
                                                }
                                                tryAwaitRelease()
                                            } finally {
                                                talkPressed = false
                                                if (voiceStarted) engine?.stopTalking()
                                            }
                                        })
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(Icons.Default.Mic, null, tint = Color.White, modifier = Modifier.size(if (talkPressed) 42.dp else 34.dp))
                                    Text(if (talkPressed) "TALKING..." else "HOLD TO TALK", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Black)
                                    Text(if (talkPressed) "Keep holding" else "Release to stop", color = Color.White, fontSize = 10.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                        Text(if (selectedTarget == "*") "Voice will be sent to all discovered devices." else "Voice will be sent only to the selected device.", color = Color.LightGray, fontSize = 12.sp)
                        Spacer(Modifier.height(10.dp))
                        Text("Tip: All phones must be on the same Wi-Fi or hotspot, with Nexa Talk open and connected.", color = Color.LightGray, fontSize = 11.sp)
                    }
                    1 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("DEVICES ON THIS NETWORK", color = Purple, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { if (!connected) connect() }) { Text("Refresh") }
                        }
                        if (peers.isEmpty()) {
                            Text("No devices found. Connect another phone to the same Wi-Fi/hotspot and open Nexa Talk.", color = Color.LightGray, fontSize = 13.sp)
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(peers, key = { it.id }) { peer ->
                                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF202033)), shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
                                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(peer.name, color = Color.White, fontWeight = FontWeight.Bold)
                                                Text("Online • ${peer.id}", color = Color(0xFF72D99A), fontSize = 10.sp)
                                            }
                                            TextButton(onClick = { selectedTarget = peer.id; tab = 2 }) { Text("Message") }
                                            TextButton(onClick = { selectedTarget = peer.id; tab = 0 }) { Text("Talk") }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { selectedTarget = "*"; tab = 0 }, modifier = Modifier.fillMaxWidth()) { Text("Open group channel") }
                    }
                    2 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = selectedTarget == "*", onClick = { selectedTarget = "*" }, label = { Text("Group chat") })
                            FilterChip(selected = selectedTarget != "*", onClick = { if (selectedTarget == "*") selectedTarget = peers.firstOrNull()?.id ?: "*" }, label = { Text("Private chat") })
                        }
                        if (selectedTarget != "*" && peers.none { it.id == selectedTarget }) {
                            Text("Selected device is offline or not discovered. Select another device from Devices.", color = Coral, fontSize = 11.sp)
                        }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            items(messages.filter { selectedTarget == "*" || it.target == selectedTarget || it.sender == selectedTarget }) { item ->
                                val mine = item.sender == "You"
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                                    Card(
                                        modifier = Modifier.widthIn(max = 300.dp),
                                        colors = CardDefaults.cardColors(containerColor = if (mine) Color(0xFF6844B8) else Color(0xFF292B3D)),
                                        shape = RoundedCornerShape(
                                            topStart = 19.dp, topEnd = 19.dp,
                                            bottomStart = if (mine) 19.dp else 5.dp,
                                            bottomEnd = if (mine) 5.dp else 19.dp
                                        )
                                    ) {
                                        Column(Modifier.padding(horizontal = 15.dp, vertical = 11.dp)) {
                                            Text(if (mine) "You" else item.sender, color = if (mine) Color(0xFFE6D9FF) else Color(0xFF9FE4D0), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                                            if (item.imagePath != null) {
                                                val bitmap = remember(item.imagePath) { BitmapFactory.decodeFile(item.imagePath)?.asImageBitmap() }
                                                if (bitmap != null) Image(bitmap, contentDescription = "Shared photo", modifier = Modifier.widthIn(max = 250.dp).heightIn(max = 250.dp), contentScale = ContentScale.Fit)
                                            } else Text(item.message, color = Color.White, fontSize = 14.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (imagePickerStatus.isNotBlank()) Text(imagePickerStatus, color = Color(0xFFB7AEC9), fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { imagePicker.launch("image/*") }) { Icon(Icons.Default.AddPhotoAlternate, contentDescription = "Send photo", tint = Purple) }
                            OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(18.dp), placeholder = { Text("Write a message…") }, singleLine = true)
                            Spacer(Modifier.width(7.dp))
                            Button(onClick = {
                                if (!connected) connect()
                                engine?.sendText(draft, selectedTarget)
                                draft = ""
                            }, enabled = draft.isNotBlank(), shape = RoundedCornerShape(15.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) { Text("Send") }
                        }
                    }
                    else -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            item {
                                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("AUDIO CONTROLS", color = Purple, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                        Text("Voice output: Phone loudspeaker", color = Color(0xFF72D99A), fontWeight = FontWeight.SemiBold)
                                        Text("Incoming voice will play on the main loudspeaker, not the small call earpiece.", color = Color.LightGray, fontSize = 11.sp)
                                        Text("Playback volume", color = Color.White)
                                        Slider(value = volume, onValueChange = { volume = it; engine?.setVolume(it) })
                                        Text("${(volume * 100).toInt()}%", color = Color.LightGray, fontSize = 11.sp)
                                        Button(onClick = {
                                            if (!permissionGranted) permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            else status = "Microphone permission is enabled"
                                        }, modifier = Modifier.fillMaxWidth()) { Text(if (permissionGranted) "Microphone permission: Allowed" else "Allow microphone") }
                                    }
                                }
                            }
                            item {
                                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                                    Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("CONNECTION", color = Purple, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                        Text("Mode: Same Wi-Fi / mobile hotspot (LAN)", color = Color.White, fontSize = 13.sp)
                                        Text("This build uses local network broadcast for device discovery, chat and voice. Router/hotspot isolation can still block device-to-device traffic.", color = Color.LightGray, fontSize = 12.sp)
                                        Text("Internet calling, Bluetooth, Wi-Fi Direct and background notifications are not included yet.", color = Coral, fontSize = 11.sp)
                                    }
                                }
                            }
                            item {
                                Text("Nexa Talk • ${Build.MODEL ?: "Android"}", color = Color.LightGray, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
