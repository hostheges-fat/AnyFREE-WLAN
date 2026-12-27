package com.anyfree.wlan.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.anyfree.wlan.AdBlock
import com.anyfree.wlan.EnginePrefs
import com.anyfree.wlan.EngineStatus
import com.anyfree.wlan.LocalVpnService
import com.anyfree.wlan.RouterProbe
import com.anyfree.wlan.TunnelState
import com.anyfree.wlan.ZteRouter
import com.anyfree.wlan.ApInfo
import com.anyfree.wlan.ChannelAdvice
import com.anyfree.wlan.ParseResult
import com.anyfree.wlan.VpnConfig
import com.anyfree.wlan.VpnConfigStore
import com.anyfree.wlan.readWifiState
import com.anyfree.wlan.recommendChannel
import com.anyfree.wlan.scanWifi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Page(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 20.dp, bottom = 120.dp)
    ) {
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
        Spacer(Modifier.height(20.dp))
        content()
    }
}

@Composable
private fun RowItem(title: String, value: String, onClick: (() -> Unit)? = null) {
    Surface(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, fontSize = 16.sp, color = Ink, modifier = Modifier.weight(1f))
            Text(value, fontSize = 15.sp, color = Muted)
            if (onClick != null) Text("  ›", fontSize = 16.sp, color = Muted)
        }
    }
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = Color.White, shadowElevation = 1.dp) {
        Column(Modifier.padding(horizontal = 18.dp)) { content() }
    }
}

@Composable
private fun Notice(text: String) {
    if (text.isNotEmpty()) {
        Spacer(Modifier.height(14.dp))
        Text(text, fontSize = 14.sp, color = Muted)
    }
}

@Composable
fun ConnectScreen(mode: ConnectMode, onModeChange: (ConnectMode) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adBlock by remember { mutableStateOf(EnginePrefs.adBlockEnabled(context)) }
    val engineStatus by TunnelState.status.collectAsState()
    val blockedCount by TunnelState.blockedCount.collectAsState()
    var notice by remember { mutableStateOf("") }
    var configs by remember { mutableStateOf<List<VpnConfig>>(emptyList()) }
    var selectedFile by remember { mutableStateOf<String?>(null) }
    var ruleCount by remember { mutableIntStateOf(-1) }

    fun refresh() {
        configs = VpnConfigStore.list(context)
        selectedFile = VpnConfigStore.selected(context)
    }

    LaunchedEffect(Unit) {
        refresh()
        ruleCount = withContext(Dispatchers.IO) { AdBlock.ruleCount(context) }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val name = queryDisplayName(context, uri) ?: "配置"
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()?.readText()
                }.getOrNull()
                if (text == null) ParseResult.Err("读不了这个文件")
                else VpnConfigStore.import(context, name, text)
            }
            notice = when (result) {
                is ParseResult.Ok -> {
                    VpnConfigStore.select(context, result.config.fileName)
                    "已导入 ${result.config.name}"
                }
                is ParseResult.Err -> result.reason
            }
            refresh()
        }
    }

    Page("连接") {
        Group {
            RowItem("直连优化", if (mode == ConnectMode.DIRECT) "已开启" else "未开启") {
                onModeChange(ConnectMode.DIRECT)
                EnginePrefs.setModeIsVpn(context, false)
                notice = "已切到直连"
            }
            HorizontalDivider(color = Color(0xFFF0F0F2))
            RowItem("VPN", if (mode == ConnectMode.VPN) "已开启" else "未开启") {
                onModeChange(ConnectMode.VPN)
                EnginePrefs.setModeIsVpn(context, true)
                notice = "已切到 VPN"
            }
        }
        Spacer(Modifier.height(16.dp))
        Group {
            if (configs.isEmpty()) {
                RowItem("还没有配置", "")
            } else {
                configs.forEachIndexed { index, config ->
                    if (index > 0) HorizontalDivider(color = Color(0xFFF0F0F2))
                    RowItem(
                        config.name,
                        if (config.fileName == selectedFile) "已选" else config.protocol.label
                    ) {
                        VpnConfigStore.select(context, config.fileName)
                        selectedFile = config.fileName
                        onModeChange(ConnectMode.VPN)
                        EnginePrefs.setModeIsVpn(context, true)
                        notice = "${config.name} · ${config.endpoint}"
                    }
                }
            }
            HorizontalDivider(color = Color(0xFFF0F0F2))
            RowItem("导入配置", ".conf / .ovpn") {
                importLauncher.launch(arrayOf("*/*"))
            }
            HorizontalDivider(color = Color(0xFFF0F0F2))
            RowItem("Proton 免费配置", "去下载") {
                // 官网下载要登录，绕不过；下完回来点导入就行
                val intent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://account.protonvpn.com/downloads#wireguard-configuration")
                )
                runCatching { context.startActivity(intent) }
                    .onFailure { notice = "打不开浏览器" }
                notice = "登录后选 WireGuard 配置下载，下完回来导入"
            }
        }
        Spacer(Modifier.height(16.dp))
        Group {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("广告拦截", fontSize = 16.sp, color = Ink)
                    Text(
                        when {
                            !adBlock -> "已关闭"
                            ruleCount < 0 -> "规则加载中"
                            blockedCount > 0 -> "已拦截 $blockedCount 条"
                            else -> "规则 $ruleCount 条"
                        },
                        fontSize = 13.sp, color = Muted
                    )
                }
                Switch(
                    checked = adBlock,
                    onCheckedChange = {
                        adBlock = it
                        EnginePrefs.setAdBlockEnabled(context, it)
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = Ink)
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        EngineButton(engineStatus) { notice = it }
        if (mode == ConnectMode.VPN) {
            Notice("VPN 内核还没接，现在只用配置的 DNS，流量不加密。")
        }
        Notice(notice)
    }
}

/** 开关本地通道。第一次开会弹系统授权，同意后才启动。 */
@Composable
private fun EngineButton(status: EngineStatus, onNotice: (String) -> Unit) {
    val context = LocalContext.current
    val prepareLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            LocalVpnService.start(context)
        } else {
            onNotice("没授权，通道开不了")
        }
    }
    val running = status == EngineStatus.RUNNING || status == EngineStatus.STARTING
    Button(
        onClick = {
            if (running) {
                LocalVpnService.stop(context)
                onNotice("已关闭")
            } else {
                val prepare = VpnService.prepare(context)
                if (prepare == null) LocalVpnService.start(context)
                else prepareLauncher.launch(prepare)
            }
        },
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Color.White),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        Text(
            when (status) {
                EngineStatus.RUNNING -> "关闭通道"
                EngineStatus.STARTING -> "开启中…"
                EngineStatus.FAILED -> "重新开启"
                EngineStatus.STOPPED -> "开启拦截和直连"
            },
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold
        )
    }
    if (status == EngineStatus.FAILED && TunnelState.lastError.isNotEmpty()) {
        Notice(TunnelState.lastError)
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()

@Composable
fun CaptureScreen() {
    val context = LocalContext.current
    val status by TunnelState.status.collectAsState()
    val entries by TunnelState.entries.collectAsState()
    val queryCount by TunnelState.queryCount.collectAsState()
    val blockedCount by TunnelState.blockedCount.collectAsState()
    var notice by remember { mutableStateOf("") }
    val running = status == EngineStatus.RUNNING || status == EngineStatus.STARTING

    Page("抓包") {
        Text(
            when {
                running && entries.isEmpty() -> "正在抓，还没有请求。打开任意 app 试试。"
                running -> "已抓 $queryCount 条，拦截 $blockedCount 条"
                entries.isEmpty() -> "开始后，这里会列出每个域名请求。"
                else -> "已停止，共 $queryCount 条，拦截 $blockedCount 条"
            },
            fontSize = 15.sp, color = Muted
        )
        Spacer(Modifier.height(16.dp))
        EngineButton(status) { notice = it }
        if (entries.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            RowItem("清空列表", "") {
                TunnelState.clearEntries()
                TunnelState.resetCounters()
            }
            Spacer(Modifier.height(8.dp))
            Group {
                entries.take(100).forEachIndexed { index, entry ->
                    if (index > 0) HorizontalDivider(color = Color(0xFFF0F0F2))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.host, fontSize = 15.sp, color = Ink)
                            Text(
                                "${entry.timeText} · ${entry.qtype} · ${entry.upstream}",
                                fontSize = 12.sp, color = Muted
                            )
                        }
                        Text(
                            entry.action,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (entry.action == "已拦截") Color(0xFFFF3B30) else Muted
                        )
                    }
                }
            }
            if (entries.size > 100) {
                Notice("只显示最近 100 条")
            }
        }
        Notice(notice)
    }
}

@Composable
fun RouterScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var aps by remember { mutableStateOf<List<ApInfo>>(emptyList()) }
    var advice24 by remember { mutableStateOf<ChannelAdvice?>(null) }
    var advice5 by remember { mutableStateOf<ChannelAdvice?>(null) }
    var scanned by remember { mutableStateOf(false) }
    var probing by remember { mutableStateOf(false) }
    var probes by remember { mutableStateOf<List<RouterProbe>>(emptyList()) }

    fun runScan() {
        if (scanning) return
        scanning = true
        notice = "正在扫周边 WiFi"
        scope.launch {
            val result = withContext(Dispatchers.IO) { scanWifi(context) }
            aps = result
            advice24 = recommendChannel(result, "2.4GHz")
            advice5 = recommendChannel(result, "5GHz")
            scanned = true
            scanning = false
            notice = if (result.isEmpty()) {
                "没扫到。确认定位权限和 WiFi 都开着。"
            } else {
                "扫到 ${result.size} 个网络"
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) runScan() else notice = "没定位权限，系统不给扫描结果"
    }

    fun startOptimize() {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) runScan()
        else permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    Page("路由器") {
        Group {
            RowItem(
                "巡天 BE3600 Pro",
                when {
                    probing -> "探测中"
                    probes.any { it.reachable } -> "已找到"
                    probes.isNotEmpty() -> "没找到"
                    else -> "未探测"
                }
            ) {
                if (!probing) {
                    probing = true
                    notice = "正在找路由器"
                    scope.launch {
                        probes = withContext(Dispatchers.IO) { ZteRouter.probe(context) }
                        probing = false
                        notice = if (probes.any { it.reachable }) {
                            "找到了。改信道先用下面优选，手动改一次。"
                        } else {
                            "没找到。确认连的是家里 WiFi。"
                        }
                    }
                }
            }
            probes.forEach { probe ->
                HorizontalDivider(color = Color(0xFFF0F0F2))
                RowItem(probe.address, probe.detail)
            }
            HorizontalDivider(color = Color(0xFFF0F0F2))
            RowItem("在线设备", "—") { notice = "登录流程还没摸清，先探测" }
            HorizontalDivider(color = Color(0xFFF0F0F2))
            RowItem("WiFi 设置", "") { notice = "登录流程还没摸清，先探测" }
            HorizontalDivider(color = Color(0xFFF0F0F2))
            RowItem("重启", "") { notice = "登录流程还没摸清，先探测" }
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { startOptimize() },
            enabled = !scanning,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
        ) {
            Text(
                if (scanning) "扫描中" else "信道自动优选",
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold
            )
        }

        if (scanned && aps.isNotEmpty()) {
            val current = remember { readWifiState(context) }
            Spacer(Modifier.height(16.dp))
            Group {
                advice5?.let { advice ->
                    RowItem("5GHz 推荐信道 ${advice.bestChannel}", advice.reason) {
                        copyText(context, advice.bestChannel.toString())
                        notice = "已复制信道 ${advice.bestChannel}，去路由器里改"
                    }
                }
                if (advice5 != null && advice24 != null) {
                    HorizontalDivider(color = Color(0xFFF0F0F2))
                }
                advice24?.let { advice ->
                    RowItem("2.4GHz 推荐信道 ${advice.bestChannel}", advice.reason) {
                        copyText(context, advice.bestChannel.toString())
                        notice = "已复制信道 ${advice.bestChannel}，去路由器里改"
                    }
                }
                if (current.connected && current.channel > 0) {
                    HorizontalDivider(color = Color(0xFFF0F0F2))
                    RowItem("你现在在 ${current.band} 信道 ${current.channel}", current.ssid)
                }
            }
            Spacer(Modifier.height(16.dp))
            Group {
                Column(Modifier.padding(vertical = 16.dp)) {
                    Text("2.4GHz 信道占用", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Spacer(Modifier.height(10.dp))
                    ChannelChart(aps.filter { it.band == "2.4GHz" }, (1..13).toList())
                    Spacer(Modifier.height(16.dp))
                    Text("5GHz 信道占用", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Spacer(Modifier.height(10.dp))
                    ChannelChart(
                        aps.filter { it.band == "5GHz" },
                        listOf(36, 40, 44, 48, 52, 56, 60, 64, 149, 153, 157, 161, 165)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("柱子越高，这条信道越挤。", fontSize = 13.sp, color = Muted)
                }
            }
            Spacer(Modifier.height(16.dp))
            Group {
                aps.take(12).forEachIndexed { index, ap ->
                    if (index > 0) HorizontalDivider(color = Color(0xFFF0F0F2))
                    RowItem(
                        ap.ssid.ifBlank { "隐藏网络" },
                        "${ap.band} · 信道 ${ap.channel} · ${ap.rssi}dBm"
                    )
                }
            }
        }
        Notice(notice)
    }
}

private fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("信道", text))
}

/** 每条信道一根柱，高度按该信道上最强信号算，空信道留一截底。 */
@Composable
private fun ChannelChart(aps: List<ApInfo>, channels: List<Int>) {
    val strongest = channels.map { channel ->
        aps.filter { it.channel == channel }.maxOfOrNull { it.rssi } ?: -100
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
    ) {
        val slot = size.width / channels.size
        val barWidth = slot * 0.55f
        channels.forEachIndexed { index, _ ->
            val rssi = strongest[index]
            val fraction = ((rssi + 100) / 60f).coerceIn(0.04f, 1f)
            val barHeight = size.height * fraction
            drawRoundRect(
                color = if (rssi <= -100) Color(0xFFE5E5EA) else Ink,
                topLeft = Offset(index * slot + (slot - barWidth) / 2, size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2, barWidth / 2)
            )
        }
    }
    Row(Modifier.fillMaxWidth()) {
        channels.forEach { channel ->
            Text(
                channel.toString(),
                fontSize = 10.sp,
                color = Muted,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}
