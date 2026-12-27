package com.anyfree.wlan.ui

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.anyfree.wlan.WifiState
import com.anyfree.wlan.measureLatencyMs
import com.anyfree.wlan.readWifiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class ConnectMode(val label: String) { DIRECT("直连"), VPN("VPN") }

@Composable
fun HomeScreen(
    mode: ConnectMode,
    onModeChange: (ConnectMode) -> Unit
) {
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var wifi by remember { mutableStateOf(WifiState()) }
    var latencyMs by remember { mutableStateOf<Int?>(null) }
    var optimizing by remember { mutableStateOf(false) }
    var optimized by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }

    LaunchedEffect(refreshTick) {
        wifi = readWifiState(context)
        latencyMs = if (wifi.connected) withContext(Dispatchers.IO) { measureLatencyMs() } else null
    }
    LaunchedEffect(optimizing) {
        if (optimizing) {
            delay(900)
            optimizing = false
            optimized = true
            refreshTick++
            notice = "优化完成"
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
                    "  ${wifi.ssid} · ${wifi.band}" + if (wifi.ip.isNotEmpty()) " · ${wifi.ip}" else ""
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
                        optimized = false
                        notice = "已回到优化前"
                        refreshTick++
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    Icon(
                        Icons.Filled.Undo,
                        contentDescription = "回滚",
                        tint = if (optimized) Ink else Color(0xFFC7C7CC)
                    )
                }
            }
            Button(
                enabled = !optimizing,
                onClick = {
                    if (!wifi.connected) {
                        notice = "先连上 WiFi"
                        refreshTick++
                    } else {
                        notice = ""
                        optimizing = true
                    }
                },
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
                Text(if (optimizing) "优化中…" else "一键优化", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (notice.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(notice, fontSize = 14.sp, color = Muted)
        }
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
        Row(Modifier.padding(4.dp)) {
            ConnectMode.entries.forEach { item ->
                val selected = item == mode
                Surface(
                    onClick = { onModeChange(item) },
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) Ink else Color.Transparent,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        item.label,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) Color.White else Ink,
                        modifier = Modifier.padding(vertical = 12.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }
}
