package com.anyfree.wlan.ui

import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyfree.wlan.EngineStatus
import com.anyfree.wlan.LocalVpnService
import com.anyfree.wlan.ScoreHistory
import com.anyfree.wlan.TunnelState
import com.anyfree.wlan.VpnConfigStore
import com.anyfree.wlan.VpnProtocol
import com.anyfree.wlan.WattRoute
import com.anyfree.wlan.WifiState
import com.anyfree.wlan.SingBoxEngine
import com.anyfree.wlan.WireGuardEngine
import com.anyfree.wlan.measureLatencyMs
import com.anyfree.wlan.readWifiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ConnectMode(val label: String) { DIRECT("直连"), VPN("三合一") }

@Composable
fun HomeScreen(
    mode: ConnectMode,
    onModeChange: (ConnectMode) -> Unit
) {
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var wifi by remember { mutableStateOf(WifiState()) }
    var latencyMs by remember { mutableStateOf<Int?>(null) }
    var notice by remember { mutableStateOf("") }
    var history by remember { mutableStateOf<List<ScoreHistory.Point>>(emptyList()) }
    val localStatus by TunnelState.status.collectAsState()
    val blockedCount by TunnelState.blockedCount.collectAsState()
    val wgStatus by WireGuardEngine.status.collectAsState()
    val wgName by WireGuardEngine.runningName.collectAsState()
    val sbStatus by SingBoxEngine.status.collectAsState()
    val sbName by SingBoxEngine.runningName.collectAsState()
    val routeResults by WattRoute.results.collectAsState()
    val routeProbing by WattRoute.probing.collectAsState()

    // 优化状态只认引擎真状态，不自己记一个假开关
    // 任一引擎在跑都算已优化，切模式不能让回滚变死按钮
    val optimized = sbStatus == EngineStatus.RUNNING ||
        wgStatus == EngineStatus.RUNNING || localStatus == EngineStatus.RUNNING
    val optimizing = localStatus == EngineStatus.STARTING ||
        wgStatus == EngineStatus.STARTING ||
        sbStatus == EngineStatus.STARTING

    var pendingWg by remember { mutableStateOf(false) }
    val prepareLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            if (pendingWg) {
                val selected = VpnConfigStore.list(context)
                    .firstOrNull { it.fileName == VpnConfigStore.selected(context) }
                if (selected != null) SingBoxEngine.start(context, selected)
            } else {
                startDirect(context)
            }
        } else {
            notice = "没授权，优化开不了"
        }
        pendingWg = false
    }

    fun startOptimize() {
        // 户外流量也要能开，不拿 WiFi 卡优化
        notice = ""
        if (mode == ConnectMode.VPN) {
            val selected = VpnConfigStore.list(context)
                .firstOrNull { it.fileName == VpnConfigStore.selected(context) }
            when {
                selected == null -> notice = "先去连接页导入或选一份配置"
                selected.protocol == VpnProtocol.OPENVPN ->
                    notice = "OpenVPN 内核还没接，换 WireGuard 配置"
                else -> {
                    pendingWg = true
                    val prepare = VpnService.prepare(context)
                    if (prepare == null) {
                        SingBoxEngine.start(context, selected)
                        pendingWg = false
                    } else { notice = "系统会弹授权，点允许"; prepareLauncher.launch(prepare) }
                }
            }
        } else {
            if (wgStatus == EngineStatus.RUNNING || wgStatus == EngineStatus.STARTING) {
                WireGuardEngine.stop(context)
            }
            if (sbStatus == EngineStatus.RUNNING || sbStatus == EngineStatus.STARTING) {
                SingBoxEngine.stop(context)
            }
            val prepare = VpnService.prepare(context)
            if (prepare == null) startDirect(context)
            else { notice = "系统会弹授权，点允许"; prepareLauncher.launch(prepare) }
        }
    }

    LaunchedEffect(mode) { notice = "" }
    LaunchedEffect(refreshTick) {
        // 5 秒刷新一次，首页数据不能是进门那一刻的标本
        while (true) {
            wifi = readWifiState(context)
            if (wifi.connected) ScoreHistory.record(context, wifi.score)
            history = ScoreHistory.load(context)
            latencyMs = withContext(Dispatchers.IO) { measureLatencyMs() }
            kotlinx.coroutines.delay(5000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 20.dp, bottom = 120.dp)
    ) {
        Text("AnyFREE：WLAN", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(if (wifi.connected) Good else Color(0xFFC7C7CC), CircleShape)
            )
            Text(
                text = if (wifi.connected) {
                    "  ${wifi.ssid.ifBlank { "WiFi" }} · ${wifi.band}" + if (wifi.ip.isNotEmpty()) " · ${wifi.ip}" else ""
                } else "  未连接",
                fontSize = 14.sp, color = Muted
            )
        }

        Spacer(Modifier.height(28.dp))
        ScoreBlock(wifi)

        Spacer(Modifier.height(28.dp))
        DataGrid(wifi, latencyMs)

        Spacer(Modifier.height(24.dp))
        ModeSegment(mode, onModeChange)

        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = Color.White,
                shadowElevation = 2.dp,
                modifier = Modifier.size(56.dp)
            ) {
                IconButton(
                    enabled = optimized && !optimizing,
                    onClick = {
                        if (sbStatus == EngineStatus.RUNNING) SingBoxEngine.stop(context)
                        if (wgStatus == EngineStatus.RUNNING) WireGuardEngine.stop(context)
                        if (localStatus == EngineStatus.RUNNING) LocalVpnService.stop(context)
                        notice = "已关闭，回到优化前"
                        refreshTick++
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = "回滚",
                        tint = if (optimized) Ink else Color(0xFFC7C7CC)
                    )
                }
            }
            Button(
                enabled = !optimizing && !optimized,
                onClick = { startOptimize() },
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Ink,
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFF3A3A3C),
                    disabledContentColor = Color.White
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
            ) {
                Text(when { optimizing -> "优化中…"; optimized -> "已优化"; else -> "一键优化" }, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        val statusLine = when {
            sbStatus == EngineStatus.RUNNING ->
                "三合一运行中：$sbName · 内地直连国际 VPN 广告全拦"
            sbStatus == EngineStatus.FAILED && SingBoxEngine.lastError.isNotEmpty() ->
                SingBoxEngine.lastError
            wgStatus == EngineStatus.RUNNING -> "VPN 已连上：$wgName"
            wgStatus == EngineStatus.FAILED && WireGuardEngine.lastError.isNotEmpty() ->
                WireGuardEngine.lastError
            localStatus == EngineStatus.RUNNING -> buildString {
                append("拦截和直连运行中")
                if (blockedCount > 0) append(" · 已拦截 $blockedCount 条")
                if (routeResults.isNotEmpty()) append(" · 已优选 ${routeResults.size} 条线路")
                else if (routeProbing) append(" · 正在选最快的线路")
            }
            localStatus == EngineStatus.FAILED && TunnelState.lastError.isNotEmpty() ->
                TunnelState.lastError
            else -> ""
        }
        if (notice.isNotEmpty() || statusLine.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(notice.ifEmpty { statusLine }, fontSize = 14.sp, color = Muted)
        }
        if (history.size >= 2) {
            Spacer(Modifier.height(28.dp))
            Text("24 小时评分", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Spacer(Modifier.height(10.dp))
            ScoreCurve(history)
        }
    }
}

/** 直连优化 = 本地通道（拦截/分流）+ Watt 选路预热，两件都真跑。 */
private fun startDirect(context: android.content.Context) {
    LocalVpnService.start(context)
    WattRoute.probeAllAsync()
}

@Composable
private fun ScoreCurve(points: List<ScoreHistory.Point>) {
    val now = points.last().timeMs
    val start = now - 24 * 60 * 60 * 1000L
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(72.dp)
    ) {
        val coords = points.map { point ->
            val x = ((point.timeMs - start).toFloat() / (now - start).coerceAtLeast(1)) * size.width
            val y = size.height - (point.score / 100f) * size.height
            Offset(x.coerceIn(0f, size.width), y.coerceIn(4f, size.height - 4f))
        }
        for (i in 1 until coords.size) {
            drawLine(Ink, coords[i - 1], coords[i], strokeWidth = 3f, cap = StrokeCap.Round)
        }
        coords.lastOrNull()?.let { drawCircle(Ink, radius = 5f, center = it) }
    }
}

@Composable
private fun ScoreBlock(wifi: WifiState) {
    val score by animateIntAsState(
        targetValue = wifi.score,
        animationSpec = spring(stiffness = 90f),
        label = "score"
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 10.dp.toPx()
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(stroke / 2, stroke / 2)
                drawArc(
                    color = Color(0xFFE5E5EA), startAngle = -90f, sweepAngle = 360f,
                    useCenter = false, topLeft = topLeft, size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color = Ink, startAngle = -90f, sweepAngle = 360f * score / 100f,
                    useCenter = false, topLeft = topLeft, size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (wifi.connected) "$score" else "—",
                    fontSize = 52.sp, fontWeight = FontWeight.Bold, color = Ink
                )
                Text("评分", fontSize = 13.sp, color = Muted)
            }
        }
        Spacer(Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(wifi.diagnosis, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink, lineHeight = 32.sp)
            Spacer(Modifier.height(8.dp))
            Text(wifi.diagnosisDetail, fontSize = 15.sp, color = Muted, lineHeight = 21.sp)
        }
    }
}

@Composable
private fun DataGrid(wifi: WifiState, latencyMs: Int?) {
    Surface(shape = RoundedCornerShape(20.dp), color = Color.White, shadowElevation = 1.dp) {
        Column(Modifier.padding(vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                DataCell(
                    "延迟", latencyMs?.let { "$it" } ?: "—", "ms",
                    Modifier.weight(1f)
                )
                DataCell(
                    "协商速率",
                    if (wifi.connected && wifi.linkSpeedMbps > 0) "${wifi.linkSpeedMbps}" else "—",
                    "Mbps", Modifier.weight(1f)
                )
            }
            HorizontalDivider(color = Color(0xFFF0F0F2), modifier = Modifier.padding(horizontal = 18.dp))
            Row(Modifier.fillMaxWidth()) {
                DataCell(
                    "信号", if (wifi.connected) "${wifi.rssi}" else "—", "dBm",
                    Modifier.weight(1f)
                )
                DataCell(
                    "信道",
                    if (wifi.connected && wifi.channel > 0) "${wifi.channel}" else "—",
                    wifi.band, Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun DataCell(label: String, value: String, unit: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(label, fontSize = 13.sp, color = Muted)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Ink)
            if (unit.isNotEmpty()) {
                Text(" $unit", fontSize = 14.sp, color = Muted, modifier = Modifier.padding(bottom = 5.dp))
            }
        }
    }
}

@Composable
private fun ModeSegment(mode: ConnectMode, onModeChange: (ConnectMode) -> Unit) {
    Surface(shape = RoundedCornerShape(999.dp), color = Color(0xFFEDEDF0)) {
        BoxWithConstraints(Modifier.padding(4.dp)) {
            val segmentWidth = maxWidth / ConnectMode.entries.size
            val pillOffset by animateDpAsState(
                targetValue = segmentWidth * mode.ordinal,
                animationSpec = spring(stiffness = 320f, dampingRatio = 0.82f),
                label = "modePill"
            )
            // 选中胶囊滑过去，不闪切
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Ink,
                modifier = Modifier
                    .offset(x = pillOffset)
                    .size(width = segmentWidth, height = 48.dp)
            ) {}
            Row {
                ConnectMode.entries.forEach { item ->
                    val selected = item == mode
                    val textColor by animateColorAsState(
                        targetValue = if (selected) Color.White else Ink,
                        animationSpec = spring(stiffness = 380f),
                        label = "modeText"
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onModeChange(item) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            item.label,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor
                        )
                    }
                }
            }
        }
    }
}
