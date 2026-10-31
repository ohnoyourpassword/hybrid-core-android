package com.hybridcore.app

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hybridcore.app.data.Profile
import com.hybridcore.app.data.ProfileParser
import com.hybridcore.app.vpn.HybridVpnService

class MainActivity : ComponentActivity() {
    private var onVpnPermission by mutableStateOf<(() -> Unit)?>(null)
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) onVpnPermission?.invoke()
        onVpnPermission = null
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val parsed = ProfileParser.parseText(reader.readText())
            importedProfiles = importedProfiles + parsed
            if (selectedId == null) selectedId = parsed.firstOrNull()?.id
        }
    }
    private var importedProfiles by mutableStateOf(emptyList<Profile>())
    private var selectedId by mutableStateOf<String?>(null)
    private var connected by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Color(0xFF090909), surface = Color(0xFF151515),
                primary = Color.White, onPrimary = Color.Black, onBackground = Color.White,
                onSurface = Color.White, secondary = Color(0xFFAAAAAA)
            )) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF090909)) {
                    HomeScreen(importedProfiles, selectedId, connected,
                        onImport = { importFile.launch("*/*") },
                        onSelect = { selectedId = it },
                        onConnect = { toggleVpn() })
                }
            }
        }
    }

    private fun toggleVpn() {
        if (connected) {
            startService(Intent(this, HybridVpnService::class.java).setAction(HybridVpnService.ACTION_STOP))
            connected = false
            return
        }
        val prepare = VpnService.prepare(this)
        val start = { startForegroundService(Intent(this, HybridVpnService::class.java).setAction(HybridVpnService.ACTION_START)); connected = true }
        if (prepare == null) start() else { onVpnPermission = start; vpnPermission.launch(prepare) }
    }
}

@Composable
private fun HomeScreen(profiles: List<Profile>, selectedId: String?, connected: Boolean,
                       onImport: () -> Unit, onSelect: (String) -> Unit, onConnect: () -> Unit) {
    val selected = profiles.firstOrNull { it.id == selectedId }
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Text("HYBRID CORE", fontSize = 13.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(30.dp))
        Text("Connection", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text(if (connected) "Preview running" else "Disconnected", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        Text(selected?.name ?: "No server selected", color = Color.Gray, fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onConnect, enabled = selected != null || connected,
            modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
            Text(if (connected) "STOP PREVIEW" else "START PREVIEW", fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        Spacer(Modifier.height(32.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("SERVERS", modifier = Modifier.weight(1f), fontSize = 12.sp, letterSpacing = 2.sp, color = Color.Gray)
            Text("＋ IMPORT", Modifier.clickable(onClick = onImport).padding(8.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        if (profiles.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Import a subscription or proxy URI", color = Color.Gray)
            }
        } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(profiles, key = { it.id }) { profile ->
                val active = profile.id == selectedId
                Row(Modifier.fillMaxWidth().background(if (active) Color(0xFF252525) else Color(0xFF141414), RoundedCornerShape(12.dp))
                    .clickable { onSelect(profile.id) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(profile.name, fontWeight = FontWeight.Medium)
                        Text("${profile.protocol.uppercase()}  ·  ${profile.server}:${profile.port}", color = Color.Gray, fontSize = 12.sp)
                    }
                    if (active) Text("SELECTED", color = Color.LightGray, fontSize = 10.sp)
                }
            }
        }
        Text("PREVIEW ONLY · NO VPN TUNNEL YET", color = Color(0xFF777777), fontSize = 9.sp, letterSpacing = 1.sp)
    }
}
