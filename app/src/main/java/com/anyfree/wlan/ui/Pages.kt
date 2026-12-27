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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.anyfree.wlan.AdBlock
import com.anyfree.wlan.HttpsFilter
import com.anyfree.wlan.MitmProxy
import com.anyfree.wlan.EnginePrefs
import com.anyfree.wlan.EngineStatus
import com.anyfree.wlan.LocalVpnService
import com.anyfree.wlan.RouterProbe
import com.anyfree.wlan.TunnelState
import com.anyfree.wlan.WattRoute
import com.anyfree.wlan.ZteRouter
import com.anyfree.wlan.ApInfo
import com.anyfree.wlan.ChannelAdvice
import com.anyfree.wlan.ParseResult
import com.anyfree.wlan.VpnConfig
import com.anyfree.wlan.VpnConfigStore
import com.anyfree.wlan.VpnProtocol
import com.anyfree.wlan.SingBoxEngine
import com.anyfree.wlan.WireGuardEngine
import com.anyfree.wlan.readWifiState
import com.anyfree.wlan.recommendChannel
import com.anyfree.wlan.scanWifi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
        enabled = true, // enabled=false 会把纯展示行文字变灰，像坏了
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
    val wgStatus by WireGuardEngine.status.collectAsState()
    val wgName by WireGuardEngine.runningName.collectAsState()
    val sbStatus by SingBoxEngine.status.collectAsState()
    val sbName by SingBoxEngine.runningName.collectAsState()
    var wgTraffic by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val routeResults by WattRoute.results.collectAsState()
    val routeProbing by WattRoute.probing.collectAsState()

    fun refresh() {
        configs = VpnConfigStore.list(context)
        selectedFile = VpnConfigStore.selected(context)
    }

    LaunchedEffect(wgStatus) {
        while (wgStatus == EngineStatus.RUNNING) {
            wgTraffic = withContext(Dispatchers.IO) { WireGuardEngine.trafficBytes(context) }
            delay(2000)
        }
        wgTraffic = null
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
            RowItem("直连优化", if (mode == ConnectMode.DIRECT) "已选" else "") {
                onModeChange(ConnectMode.DIRECT)
                EnginePrefs.setModeIsVpn(context, false)
                notice = "已切到直连"
            }
            HorizontalDivider(color = Color(0xFFF0F0F2))
            RowItem("三合一", if (mode == ConnectMode.VPN) "已选" else "") {
                onModeChange(ConnectMode.VPN)
                EnginePrefs.setModeIsVpn(context, true)
                notice = "已切到三合一"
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
                        notice = when {
                            sbStatus == EngineStatus.RUNNING &&
                                config.protocol == VpnProtocol.WIREGUARD -> {
                                SingBoxEngine.start(context, config)
                                "正在切到 ${config.name}"
                            }
                            config.protocol == VpnProtocol.OPENVPN ->
                                "已选 ${config.name}，但 OpenVPN 内核还没接，连不了"
                            else -> "已选 ${config.name}"
                        }
                    }
                }
            }
            if (selectedFile != null) {
                HorizontalDivider(color = Color(0xFFF0F0F2))
                RowItem(if (confirmDelete) "再点一次确认删除" else "删除已选配置", "") {
                    if (!confirmDelete) { confirmDelete = true; notice = "删了要重新导入"; return@RowItem }
                    confirmDelete = false
                    if (sbStatus == EngineStatus.RUNNING || wgStatus == EngineStatus.RUNNING) {
                        SingBoxEngine.stop(context); WireGuardEngine.stop(context)
                    }
                    VpnConfigStore.delete(context, selectedFile!!)
                    VpnConfigStore.select(context, null)
                    notice = "已删除"
                    refresh()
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
                notice = runCatching { context.startActivity(intent) }
                    .fold({ "登录后选 WireGuard 配置下载，下完回来导入" }, { "打不开浏览器" })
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
                            engineStatus != EngineStatus.RUNNING && sbStatus != EngineStatus.RUNNING ->
                                "规则 $ruleCount 条 · 开通道后生效"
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
                        SingBoxEngine.reloadIfRunning(context)
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = Ink)
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        HttpsFilterGroup { notice = it }
        Spacer(Modifier.height(16.dp))
        Group {
            RowItem(
                "直连选路测速",
                when {
                    routeProbing -> "测速中"
                    routeResults.isEmpty() -> "未测"
                    else -> "已优选 ${routeResults.size} 个"
                }
            ) {
                if (!routeProbing) {
                    notice = "正在给 GitHub、Steam 选最快的 IP"
                    WattRoute.probeAllAsync()
                }
            }
            routeResults.forEach { result ->
                HorizontalDivider(color = Color(0xFFF0F0F2))
                RowItem(result.host, "${result.ip} · ${result.latencyMs}ms")
            }
        }
        Spacer(Modifier.height(16.dp))
        EngineButton(mode, configs.firstOrNull { it.fileName == selectedFile }) { notice = it }
        if (sbStatus == EngineStatus.RUNNING) {
            Notice("三合一运行中：$sbName。内地直连，国际走 VPN，广告全拦。")
        } else if (wgStatus == EngineStatus.RUNNING) {
            val traffic = wgTraffic?.let {
                " · ↓${formatBytes(it.first)} ↑${formatBytes(it.second)}"
            }.orEmpty()
            Notice("VPN 已连上：$wgName$traffic。拦截和抓包暂停，关 VPN 后恢复。")
        } else if (mode == ConnectMode.VPN) {
            val selected = configs.firstOrNull { it.fileName == selectedFile }
            Notice(
                when {
                    selected == null -> "先导入或选一份配置"
                    selected.protocol == VpnProtocol.OPENVPN ->
                        "OpenVPN 内核还没接，这份暂时连不了。WireGuard 配置可以直接连。"
                    else -> "一个开关：内地直连，国际走 VPN，广告全拦。"
                }
            )
        }
        Notice(notice)
    }
}

/**
 * 开关通道。安卓只能开一个 VPN：
 * 直连模式开本地通道（拦截/直连/抓包），VPN 模式开 WireGuard 真内核，
 * 开一个自动关另一个。第一次开会弹系统授权。
 */
@Composable
private fun EngineButton(
    mode: ConnectMode,
    selectedConfig: VpnConfig?,
    startLabel: String = "开启拦截和直连",
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val localStatus by TunnelState.status.collectAsState()
    val wgStatus by WireGuardEngine.status.collectAsState()
    val sbStatus by SingBoxEngine.status.collectAsState()
    var pendingWg by remember { mutableStateOf(false) }
    val prepareLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            if (pendingWg && selectedConfig != null) {
                SingBoxEngine.start(context, selectedConfig)
            } else {
                LocalVpnService.start(context)
            }
        } else {
            onNotice("没授权，通道开不了")
        }
        pendingWg = false
    }
    val wgRunning = wgStatus == EngineStatus.RUNNING || wgStatus == EngineStatus.STARTING
    val sbRunning = sbStatus == EngineStatus.RUNNING || sbStatus == EngineStatus.STARTING
    val localRunning = localStatus == EngineStatus.RUNNING ||
        localStatus == EngineStatus.STARTING
    Button(
        onClick = {
            when {
                sbRunning -> {
                    SingBoxEngine.stop(context)
                    onNotice("三合一已关闭")
                }
                wgRunning -> {
                    WireGuardEngine.stop(context)
                    onNotice("VPN 已关闭")
                }
                localRunning -> {
                    LocalVpnService.stop(context)
                    onNotice("已关闭")
                }
                mode == ConnectMode.VPN -> when {
                    selectedConfig == null -> onNotice("先导入或选一份配置")
                    selectedConfig.protocol == VpnProtocol.OPENVPN ->
                        onNotice("OpenVPN 内核还没接，换 WireGuard 配置")
                    else -> {
                        pendingWg = true
                        val prepare = VpnService.prepare(context)
                        if (prepare == null) {
                            SingBoxEngine.start(context, selectedConfig)
                            pendingWg = false
                        } else { onNotice("系统会弹授权，点允许"); prepareLauncher.launch(prepare) }
                    }
                }
                else -> {
                    val prepare = VpnService.prepare(context)
                    if (prepare == null) LocalVpnService.start(context)
                    else { onNotice("系统会弹授权，点允许"); prepareLauncher.launch(prepare) }
                }
            }
        },
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Color.White),
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
    ) {
        Text(
            when {
                sbStatus == EngineStatus.RUNNING -> "关闭三合一"
                sbStatus == EngineStatus.STARTING -> "三合一开启中…"
                wgStatus == EngineStatus.RUNNING -> "关闭 VPN"
                wgStatus == EngineStatus.STARTING -> "VPN 连接中…"
                localStatus == EngineStatus.RUNNING -> "关闭通道"
                localStatus == EngineStatus.STARTING -> "开启中…"
                mode == ConnectMode.VPN -> "开启三合一"
                localStatus == EngineStatus.FAILED -> "重新开启"
                else -> startLabel
            },
            fontSize = 16.sp, fontWeight = FontWeight.SemiBold
        )
    }
    if (sbStatus == EngineStatus.FAILED && SingBoxEngine.lastError.isNotEmpty()) {
        Notice(SingBoxEngine.lastError)
    }
    if (wgStatus == EngineStatus.FAILED && WireGuardEngine.lastError.isNotEmpty()) {
        Notice(WireGuardEngine.lastError)
    }
    if (localStatus == EngineStatus.FAILED && TunnelState.lastError.isNotEmpty()) {
        Notice(TunnelState.lastError)
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1fGB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1fMB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.1fKB".format(bytes / 1e3)
    else -> "${bytes}B"
}

private fun queryDisplayName(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull()


@Composable
private fun HttpsFilterGroup(onNotice: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val proxyRunning by MitmProxy.running.collectAsState()
    val proxyBlocked by MitmProxy.blockedCount.collectAsState()
    val proxyEvent by MitmProxy.lastEvent.collectAsState()
    var caState by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        caState = withContext(Dispatchers.IO) {
            when {
                HttpsFilter.caInstalled() -> "证书已装"
                HttpsFilter.caExists(context) -> "证书已生成，没装"
                else -> "没生成"
            }
        }
    }
    Group {
        RowItem("HTTPS 过滤", caState) {
            scope.launch {
                val intent = withContext(Dispatchers.IO) { HttpsFilter.installIntent(context) }
                runCatching { context.startActivity(intent) }
                    .onFailure { onNotice("证书安装打不开") }
                if (caState != "证书已装") caState = "证书已生成，没装"
                onNotice("装好证书后，浏览器和未固定的 App 才能过滤")
            }
        }
        HorizontalDivider(color = Color(0xFFF0F0F2))
        RowItem(
            if (proxyRunning) "关闭过滤代理" else "开启过滤代理",
            if (proxyBlocked > 0) "已拦截 $proxyBlocked 条" else "127.0.0.1:${MitmProxy.PORT}"
        ) {
            if (proxyRunning) MitmProxy.stop() else MitmProxy.start(context)
        }
        if (proxyEvent.isNotEmpty()) Notice(proxyEvent)
        Notice("淘宝、支付宝、微信证书固定，解密拦不了，只走域名拦截。HTTPS 过滤对浏览器有效。")
    }
}

@Composable
fun CaptureScreen() {
    val context = LocalContext.current
    val status by TunnelState.status.collectAsState()
    val entries by TunnelState.entries.collectAsState()
    val queryCount by TunnelState.queryCount.collectAsState()
    val blockedCount by TunnelState.blockedCount.collectAsState()
    var notice by remember { mutableStateOf("") }
    var keyword by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    val running = status == EngineStatus.RUNNING || status == EngineStatus.STARTING
    val wgStatus by WireGuardEngine.status.collectAsState()
    val sbStatus by SingBoxEngine.status.collectAsState()
    val filters = listOf("全部", "已拦截", "直连", "优选", "失败")
    val shown = entries.filter { entry ->
        (filter == "全部" || entry.action == filter) &&
            (keyword.isBlank() || entry.host.contains(keyword.trim(), ignoreCase = true))
    }
    val topHost = entries.groupingBy { it.host }.eachCount()
        .maxByOrNull { it.value }

    Page("抓包") {
        Text(
            when {
                sbStatus == EngineStatus.RUNNING ->
                    "三合一运行中，域名抓包暂停。关掉三合一再抓。"
                wgStatus == EngineStatus.RUNNING ->
                    "VPN 运行中，抓包暂停。关掉 VPN 再抓。"
                running && entries.isEmpty() -> "正在抓，还没有请求。打开任意 app 试试。"
                running -> "已抓 $queryCount 条，拦截 $blockedCount 条"
                entries.isEmpty() -> "开始后，这里会列出每个域名请求。"
                else -> "已停止，共 $queryCount 条，拦截 $blockedCount 条"
            },
            fontSize = 15.sp, color = Muted
        )
        if (topHost != null && topHost.value > 1) {
            Spacer(Modifier.height(6.dp))
            Text("问得最多：${topHost.key}（${topHost.value} 次）", fontSize = 13.sp, color = Muted)
        }
        Spacer(Modifier.height(16.dp))
        EngineButton(ConnectMode.DIRECT, null, startLabel = "开始抓包") { notice = it }
        if (entries.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                placeholder = { Text("搜域名") },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { item ->
                    val selected = filter == item
                    Surface(
                        onClick = { filter = item },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) Ink else Color(0xFFEDEDF0)
                    ) {
                        Text(
                            item,
                            fontSize = 13.sp,
                            color = if (selected) Color.White else Ink,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            RowItem("复制记录", "${shown.size} 条") {
                val text = shown.joinToString("\n") { entry ->
                    "${entry.timeText} ${entry.host} ${entry.qtype} ${entry.action} " +
                        "${entry.upstream} ${entry.answers.joinToString(",")}"
                }
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                    as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("抓包记录", text))
                notice = "已复制 ${shown.size} 条"
            }
            RowItem("清空列表和计数", "") {
                TunnelState.clearEntries()
                TunnelState.resetCounters()
                notice = "已清空"
            }
            Spacer(Modifier.height(8.dp))
            if (shown.isEmpty()) {
                Notice("没有符合的记录")
            } else {
                Group {
                    shown.take(100).forEachIndexed { index, entry ->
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
                                    buildString {
                                        append("${entry.timeText} · ${entry.qtype} · ${entry.upstream}")
                                        if (entry.latencyMs >= 0) append(" · ${entry.latencyMs}ms")
                                    },
                                    fontSize = 12.sp, color = Muted
                                )
                                if (entry.answers.isNotEmpty()) {
                                    Text(
                                        entry.answers.take(3).joinToString("  "),
                                        fontSize = 12.sp, color = Muted
                                    )
                                }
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
                if (shown.size > 100) {
                    Notice("只显示最近 100 条")
                }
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
    var routerPassword by remember { mutableStateOf("") }
    var applying by remember { mutableStateOf(false) }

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
                            "找到了。下面优选完，输管理密码一键切。"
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
            // 在线设备/WiFi设置/重启登录流程没摸清前不放假入口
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
                    val currentAdvice = if (current.band == "5GHz") advice5 else advice24
                    RowItem(
                        "你现在在 ${current.band} 信道 ${current.channel}",
                        if (currentAdvice != null && currentAdvice.bestChannel == current.channel) {
                            "已经是最空的"
                        } else current.ssid
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = routerPassword,
                onValueChange = { routerPassword = it },
                placeholder = { Text("路由器管理密码，只用这一次不保存") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    if (applying) return@Button
                    applying = true
                    notice = "正在登录路由器切信道"
                    val password = routerPassword
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            ZteRouter.applyChannels(
                                context,
                                password,
                                advice24?.bestChannel,
                                advice5?.bestChannel
                            )
                        }
                        applying = false
                        if (result.ok) routerPassword = ""
                        notice = result.message
                    }
                },
                enabled = !applying && routerPassword.isNotEmpty(),
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Ink, contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text(
                    if (applying) "切换中" else "一键切到推荐信道",
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    val gateway = probes.firstOrNull { it.isGateway }?.address
                        ?: ZteRouter.gatewayCandidates(context).first()
                    val text = listOfNotNull(
                        advice5?.let { "5GHz 信道 ${it.bestChannel}" },
                        advice24?.let { "2.4GHz 信道 ${it.bestChannel}" }
                    ).joinToString("，")
                    copyText(context, text)
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("http://$gateway/"))
                    runCatching { context.startActivity(intent) }
                        .onSuccess {
                            notice = "已复制：$text。登录后在 WiFi 设置里改，改完回来重新扫描确认。"
                        }
                        .onFailure { notice = "已复制：$text。浏览器打不开，手动进 http://$gateway" }
                },
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFF0F0F2), contentColor = Ink
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text("不行就复制并打开路由器手动改", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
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
