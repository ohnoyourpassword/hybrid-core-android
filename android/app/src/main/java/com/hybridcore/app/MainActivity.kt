package com.hybridcore.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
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
    private var connectionStatus by mutableStateOf(HybridVpnService.STATUS_DISCONNECTED)
    private var connectionMessage by mutableStateOf<String?>(null)

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (intent?.action != HybridVpnService.ACTION_STATUS_CHANGED) return
            connectionStatus = intent.getStringExtra(HybridVpnService.EXTRA_STATUS)
                ?: HybridVpnService.STATUS_DISCONNECTED
            connectionMessage = intent.getStringExtra(HybridVpnService.EXTRA_MESSAGE)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = Color(0xFF090909), surface = Color(0xFF151515),
                primary = Color.White, onPrimary = Color.Black, onBackground = Color.White,
                onSurface = Color.White, secondary = Color(0xFFAAAAAA)
            )) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF090909)) {
                    HomeScreen(importedProfiles, selectedId, connectionStatus, connectionMessage,
                        onImport = { importFile.launch("*/*") },
                        onSelect = { selectedId = it },
                        onConnect = { toggleVpn() })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(HybridVpnService.ACTION_STATUS_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(statusReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(statusReceiver, filter)
        }
    }

    override fun onStop() {
        runCatching { unregisterReceiver(statusReceiver) }
        super.onStop()
    }

    private fun toggleVpn() {
        if (connectionStatus == HybridVpnService.STATUS_CONNECTED ||
            connectionStatus == HybridVpnService.STATUS_CONNECTING) {
            startService(Intent(this, HybridVpnService::class.java).setAction(HybridVpnService.ACTION_STOP))
            connectionStatus = HybridVpnService.STATUS_DISCONNECTED
            connectionMessage = null
            return
        }
        val selected = importedProfiles.firstOrNull { it.id == selectedId } ?: return
        val prepare = VpnService.prepare(this)
        val start = {
            val intent = Intent(this, HybridVpnService::class.java)
                .setAction(HybridVpnService.ACTION_START)
                .putExtra(HybridVpnService.EXTRA_PROFILE_URI, selected.uri)
                .putExtra(HybridVpnService.EXTRA_PROFILE_NAME, selected.name)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            connectionStatus = HybridVpnService.STATUS_CONNECTING
            connectionMessage = null
        }
        if (prepare == null) start() else {
            onVpnPermission = start
            vpnPermission.launch(prepare)
        }
    }
}

@Composable
private fun HomeScreen(profiles: List<Profile>, selectedId: String?, connectionStatus: String,
                       connectionMessage: String?, onImport: () -> Unit, onSelect: (String) -> Unit,
                       onConnect: () -> Unit) {
    val selected = profiles.firstOrNull { it.id == selectedId }
    Column(Modifier.fillMaxSize().padding(22.dp)) {
        Text("HYBRID CORE", fontSize = 13.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(30.dp))
        Text("Connection", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        val connected = connectionStatus == HybridVpnService.STATUS_CONNECTED
        val busy = connectionStatus == HybridVpnService.STATUS_CONNECTING
        val stateText = when (connectionStatus) {
            HybridVpnService.STATUS_CONNECTED -> "Connected"
            HybridVpnService.STATUS_CONNECTING -> "Connecting…"
            HybridVpnService.STATUS_ERROR -> "Connection failed"
            else -> "Disconnected"
        }
        Text(stateText, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        connectionMessage?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = Color(0xFFFF8A80), fontSize = 12.sp)
        }
        Text(selected?.name ?: "No server selected", color = Color.Gray, fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onConnect, enabled = selected != null || connected || busy,
            modifier = Modifier.fillMaxWidth().height(58.dp), shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
            Text(if (connected || busy) "DISCONNECT" else "CONNECT", fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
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
        Text("SING-BOX ENGINE · ANDROID VPN TUN", color = Color(0xFF777777), fontSize = 9.sp, letterSpacing = 1.sp)
    }
}
