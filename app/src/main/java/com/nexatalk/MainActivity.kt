package com.nexatalk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF10101B)
private val Panel = Color(0xFF1B1B2A)
private val Purple = Color(0xFF8B5CF6)
private val Coral = Color(0xFFFF526B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexaTalkApp() }
    }
}

@Composable
fun NexaTalkApp() {
    var tab by remember { mutableIntStateOf(0) }
    var channel by remember { mutableStateOf("Local Wi-Fi") }
    var talking by remember { mutableStateOf(false) }
    MaterialTheme(colorScheme = darkColorScheme(background = Ink, surface = Panel, primary = Purple, secondary = Coral, onBackground = Color.White, onSurface = Color.White)) {
        Scaffold(containerColor = Ink, bottomBar = {
            NavigationBar(containerColor = Panel) {
                NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.Groups, null) }, label = { Text("Talk") })
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Chat, null) }, label = { Text("Chats") })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Ink, Color(0xFF211638)))).padding(padding).padding(22.dp)) {
                Text("NEXA TALK", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Spacer(Modifier.height(8.dp))
                Text(when(tab) { 0 -> "Stay connected."; 1 -> "Your conversations."; else -> "Your connection settings." }, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(24.dp))
                when(tab) {
                    0 -> {
                        Text("COMMUNICATION MODE", color = Color.LightGray, fontSize = 11.sp, letterSpacing = 1.5.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Local Wi-Fi", "Hotspot", "Bluetooth").forEach { mode -> FilterChip(selected = channel == mode, onClick = { channel = mode }, label = { Text(mode) }) }
                        }
                        Spacer(Modifier.height(38.dp))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(224.dp).background(Purple.copy(alpha = .12f), CircleShape), contentAlignment = Alignment.Center) {
                                Button(onClick = { talking = !talking }, modifier = Modifier.size(168.dp), shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = if(talking) Coral else Purple)) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(if(talking) "TALKING" else "TALK", fontSize = 24.sp, fontWeight = FontWeight.Black); Text(if(talking) "Tap to stop" else "Tap to test UI", fontSize = 11.sp) }
                                }
                            }
                        }
                        Spacer(Modifier.height(26.dp))
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                            Column(Modifier.fillMaxWidth().padding(18.dp)) {
                                Text("LOCAL CONNECTION", color = Purple, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Spacer(Modifier.height(8.dp))
                                Text("$channel selected", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("Voice networking is not connected yet. This is the first installable UI foundation.", color = Color.LightGray, fontSize = 12.sp)
                            }
                        }
                    }
                    1 -> Text("Chat interface and local message transport are coming in the next implementation commit.", color = Color.LightGray)
                    else -> Text("Nexa Talk • Version 0.1.0\nOffline-first project. No Firebase configured.", color = Color.LightGray)
                }
            }
        }
    }
}
