package com.hybridcore.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.hybridcore.app.data.ImportException
import com.hybridcore.app.data.Importer
import com.hybridcore.app.data.Profile
import com.hybridcore.app.data.ProfileParser
import com.hybridcore.app.data.ProxyUriParser
import com.hybridcore.app.vpn.HybridVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AppBackground = Color(0xFF090909)
private val CardBackground = Color(0xFF151515)
private val MutedText = Color(0xFF888888)

class MainActivity : ComponentActivity() {
    private var onVpnPermission by mutableStateOf<(() -> Unit)?>(null)
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val action = onVpnPermission
        onVpnPermission = null
        if (result.resultCode == Activity.RESULT_OK) {
            action?.invoke()
        } else {
            connectionStatus = HybridVpnService.STATUS_ERROR
            connectionMessage = "VPN permission denied"
        }
    }
    private val filePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        importSelectedFile(uri)
    }
    private var importedProfiles by mutableStateOf(emptyList<Profile>())
    private var selectedId by mutableStateOf<String?>(null)
    private var connectionStatus by mutableStateOf(HybridVpnService.STATUS_DISCONNECTED)
    private var connectionMessage by mutableStateOf<String?>(null)
    private var showSettings by mutableStateOf(false)
    private var showImportDialog by mutableStateOf(false)
    private var importInput by mutableStateOf("")
    private var importBusy by mutableStateOf(false)
    private var importMessage by mutableStateOf<String?>(null)
    private var importError by mutableStateOf(false)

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
                background = AppBackground, surface = CardBackground,
                primary = Color.White, onPrimary = Color.Black, onBackground = Color.White,
                onSurface = Color.White, secondary = MutedText
            )) {
                Surface(Modifier.fillMaxSize(), color = AppBackground) {
                    if (showSettings) {
                        SettingsScreen(onBack = { showSettings = false })
                    } else {
                        HomeScreen(
                            profiles = importedProfiles,
                            selectedId = selectedId,
                            connectionStatus = connectionStatus,
                            connectionMessage = connectionMessage,
                            onImport = { openImportDialog() },
                            onSelect = {
                                selectedId = it
                                if (connectionStatus == HybridVpnService.STATUS_ERROR) {
                                    connectionStatus = HybridVpnService.STATUS_DISCONNECTED
                                    connectionMessage = null
                                }
                            },
                            onConnect = { toggleVpn() },
                            onOpenSettings = { showSettings = true }
                        )
                    }
                }
                if (showImportDialog) {
                    ImportDialog(
                        value = importInput,
                        busy = importBusy,
                        message = importMessage,
                        isError = importError,
                        onValueChange = { importInput = it },
                        onImportLink = { importLink(importInput) },
                        onChooseFile = { filePicker.launch("*/*") },
                        onDismiss = { closeImportDialog() },
                    )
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
        // Ask the already running service for its real state instead of
        // assuming the UI state survived the Activity recreation.
        runCatching {
            startService(
                Intent(this, HybridVpnService::class.java)
                    .setAction(HybridVpnService.ACTION_QUERY_STATUS),
            )
        }
    }

    override fun onStop() {
        runCatching { unregisterReceiver(statusReceiver) }
        super.onStop()
    }

    private fun openImportDialog() {
        importInput = ""
        importMessage = null
        importError = false
        showImportDialog = true
    }

    private fun closeImportDialog() {
        if (importBusy) return
        showImportDialog = false
        importMessage = null
        importError = false
    }

    private fun importSelectedFile(uri: Uri) {
        startImport {
            val text = contentResolver.openInputStream(uri)?.use { stream ->
                Importer.readText(stream)
            } ?: throw ImportException("Cannot open the selected file")
            ProfileParser.parseText(text)
        }
    }

    private fun importLink(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) {
            importError = true
            importMessage = "Paste a proxy URI or a subscription URL"
            return
        }
        val scheme = value.substringBefore("://", "").lowercase()
        when {
            ProxyUriParser.isSupportedScheme(value) -> startImport { ProfileParser.parseText(value) }
            scheme == "https" -> startImport { ProfileParser.parseText(Importer.fetchSubscription(value)) }
            scheme == "http" -> {
                importError = true
                importMessage = "Use an https:// subscription URL (cleartext HTTP is blocked by Android)."
            }
            value.contains("://") -> {
                importError = true
                importMessage = "Unsupported link scheme."
            }
            // Also accept a Base64 subscription blob pasted directly.
            else -> startImport { ProfileParser.parseText(value) }
        }
    }

    private fun startImport(load: () -> List<Profile>) {
        if (importBusy) return
        importBusy = true
        importMessage = null
        importError = false
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { load() } }
            importBusy = false
            result.onSuccess(::applyProfiles).onFailure { error ->
                importError = true
                importMessage = describeImportError(error)
            }
        }
    }

    private fun applyProfiles(parsed: List<Profile>) {
        if (parsed.isEmpty()) {
            importError = true
            importMessage = "No supported profiles found in the input"
            return
        }
        val known = importedProfiles.mapTo(HashSet()) { it.id }
        val fresh = parsed.filter { it.id !in known }
        if (fresh.isEmpty()) {
            importError = false
            importMessage = "These profiles are already imported"
            return
        }
        importedProfiles = importedProfiles + fresh
        if (selectedId == null) selectedId = fresh.first().id
        if (connectionStatus == HybridVpnService.STATUS_ERROR) {
            connectionStatus = HybridVpnService.STATUS_DISCONNECTED
            connectionMessage = null
        }
        importInput = ""
        importMessage = null
        importError = false
        showImportDialog = false
    }

    private fun describeImportError(error: Throwable): String =
        if (error is ImportException) {
            error.message ?: "Import failed"
        } else {
            "Unable to read the selected content"
        }

    private fun toggleVpn() {
        when (connectionStatus) {
            HybridVpnService.STATUS_CONNECTED,
            HybridVpnService.STATUS_CONNECTING -> requestDisconnect()
            HybridVpnService.STATUS_DISCONNECTING -> Unit
            else -> requestConnect()
        }
    }

    private fun requestConnect() {
        val selected = importedProfiles.firstOrNull { it.id == selectedId }
        if (selected == null) {
            connectionMessage = "Select a server before connecting"
            return
        }

        val start: () -> Unit = {
            runCatching {
                val intent = Intent(this, HybridVpnService::class.java)
                    .setAction(HybridVpnService.ACTION_START)
                    .putExtra(HybridVpnService.EXTRA_PROFILE_URI, selected.uri)
                    .putExtra(HybridVpnService.EXTRA_PROFILE_NAME, selected.name)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                connectionStatus = HybridVpnService.STATUS_CONNECTING
                connectionMessage = null
            }.onFailure { error ->
                connectionStatus = HybridVpnService.STATUS_ERROR
                connectionMessage = error.message ?: "Unable to start VPN service"
            }
        }

        val prepare = VpnService.prepare(this)
        if (prepare == null) {
            start()
        } else {
            onVpnPermission = start
            runCatching { vpnPermission.launch(prepare) }
                .onFailure {
                    onVpnPermission = null
                    connectionStatus = HybridVpnService.STATUS_ERROR
                    connectionMessage = it.message ?: "Unable to request VPN permission"
                }
        }
    }

    private fun requestDisconnect() {
        if (connectionStatus == HybridVpnService.STATUS_DISCONNECTING) return
        // The service publishes DISCONNECTING/DISCONNECTED itself; this local
        // transition only prevents a second tap from sending a duplicate STOP.
        connectionStatus = HybridVpnService.STATUS_DISCONNECTING
        connectionMessage = null
        runCatching {
            startService(
                Intent(this, HybridVpnService::class.java)
                    .setAction(HybridVpnService.ACTION_STOP),
            )
        }.onFailure { error ->
            connectionStatus = HybridVpnService.STATUS_ERROR
            connectionMessage = error.message ?: "Unable to stop VPN service"
        }
    }

}

@Composable
private fun ImportDialog(
    value: String,
    busy: Boolean,
    message: String?,
    isError: Boolean,
    onValueChange: (String) -> Unit,
    onImportLink: () -> Unit,
    onChooseFile: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Import") },
        text = {
            Column {
                Text(
                    "Paste a proxy URI or an https subscription URL, or choose a text file.",
                    color = MutedText,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    singleLine = true,
                    label = { Text("vless://… or https://…") },
                )
                message?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        it,
                        color = if (isError) Color(0xFFFF8A80) else MutedText,
                        fontSize = 11.sp,
                    )
                }
                if (busy) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onImportLink, enabled = !busy && value.isNotBlank()) {
                Text("IMPORT LINK")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onChooseFile, enabled = !busy) { Text("FILE") }
                TextButton(onClick = onDismiss, enabled = !busy) { Text("CANCEL") }
            }
        },
    )
}

@Composable
private fun HomeScreen(
    profiles: List<Profile>,
    selectedId: String?,
    connectionStatus: String,
    connectionMessage: String?,
    onImport: () -> Unit,
    onSelect: (String) -> Unit,
    onConnect: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val selected = profiles.firstOrNull { it.id == selectedId }
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("HYBRID CORE", modifier = Modifier.weight(1f), fontSize = 13.sp,
                letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
            Text("⚙", modifier = Modifier.clickable(onClick = onOpenSettings).padding(8.dp),
                fontSize = 23.sp, color = Color.White)
        }
        Spacer(Modifier.height(26.dp))
        Text("Connection", color = MutedText, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        val connected = connectionStatus == HybridVpnService.STATUS_CONNECTED
        val connecting = connectionStatus == HybridVpnService.STATUS_CONNECTING
        val disconnecting = connectionStatus == HybridVpnService.STATUS_DISCONNECTING
        val stateText = when (connectionStatus) {
            HybridVpnService.STATUS_CONNECTED -> "Connected"
            HybridVpnService.STATUS_CONNECTING -> "Connecting…"
            HybridVpnService.STATUS_DISCONNECTING -> "Disconnecting…"
            HybridVpnService.STATUS_ERROR -> "Connection failed"
            else -> "Disconnected"
        }
        Text(stateText, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
        connectionMessage?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(6.dp))
            Text(
                it,
                color = if (connectionStatus == HybridVpnService.STATUS_ERROR) Color(0xFFFF8A80) else MutedText,
                fontSize = 12.sp,
            )
        }
        Text(selected?.name ?: "No server selected", color = MutedText, fontSize = 14.sp)
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onConnect,
            enabled = !disconnecting && (selected != null || connected || connecting),
            modifier = Modifier.fillMaxWidth().height(58.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
        ) {
            Text(
                when {
                    disconnecting -> "DISCONNECTING…"
                    connected || connecting -> "DISCONNECT"
                    else -> "CONNECT"
                },
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
        }
        Spacer(Modifier.height(32.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("SERVERS", modifier = Modifier.weight(1f), fontSize = 12.sp, letterSpacing = 2.sp, color = MutedText)
            Text("＋ IMPORT", Modifier.clickable(onClick = onImport).padding(8.dp), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        if (profiles.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Import a subscription or proxy URI", color = MutedText)
            }
        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(profiles, key = { it.id }) { profile ->
                val active = profile.id == selectedId
                Row(Modifier.fillMaxWidth()
                    .background(if (active) Color(0xFF252525) else CardBackground, RoundedCornerShape(12.dp))
                    .clickable { onSelect(profile.id) }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(profile.name, fontWeight = FontWeight.Medium)
                        Text("${profile.protocol.uppercase()}  ·  ${profile.server}:${profile.port}", color = MutedText, fontSize = 12.sp)
                    }
                    if (active) Text("SELECTED", color = Color.LightGray, fontSize = 10.sp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("SING-BOX ENGINE · ANDROID VPN TUN", color = Color(0xFF777777), fontSize = 9.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("‹", modifier = Modifier.clickable(onClick = onBack).padding(end = 16.dp),
                fontSize = 32.sp, color = Color.White)
            Column {
                Text("SETTINGS", fontSize = 13.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Bold)
                Text("Hybrid Core configuration", color = MutedText, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(30.dp))
        SettingsSectionTitle("CORE ENGINE")
        EngineCard("sing-box", "Active engine · Android VPN TUN")

        Spacer(Modifier.height(28.dp))
        SettingsSectionTitle("VPN & NETWORK")
        SettingsInfoRow("VPN interface", "Android VpnService · TUN")
        SettingsInfoRow("Routing", "sing-box manages the active tunnel")
        SettingsInfoRow("DNS", "Uses the DNS configuration generated for the selected profile")
        SettingsInfoRow("IPv6", "Controlled by the current sing-box configuration")

        Spacer(Modifier.height(28.dp))
        SettingsSectionTitle("APPLICATION")
        SettingsInfoRow("Appearance", "Dark · monochrome")
        SettingsInfoRow("Version", "0.1.0-android · debug build")
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsSectionTitle(title: String) {
    Text(title, color = MutedText, fontSize = 11.sp, letterSpacing = 2.sp,
        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
}

@Composable
private fun EngineCard(title: String, subtitle: String) {
    Row(
        Modifier.fillMaxWidth()
            .background(Color(0xFF202020), RoundedCornerShape(12.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = MutedText, fontSize = 11.sp)
        }
        Text("ACTIVE", color = Color.White, fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SettingsInfoRow(title: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Text(title, modifier = Modifier.weight(0.9f), color = Color.White, fontSize = 13.sp)
        Text(value, modifier = Modifier.weight(1.1f), color = MutedText, fontSize = 12.sp)
    }
    HorizontalDivider(color = Color(0xFF242424), thickness = 0.7.dp)
}
