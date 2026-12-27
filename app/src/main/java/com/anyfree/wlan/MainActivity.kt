package com.anyfree.wlan

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import com.anyfree.wlan.ui.AnyFreeTheme
import com.anyfree.wlan.ui.Background
import com.anyfree.wlan.ui.CaptureScreen
import com.anyfree.wlan.ui.ConnectMode
import com.anyfree.wlan.ui.ConnectScreen
import com.anyfree.wlan.ui.HomeScreen
import com.anyfree.wlan.ui.Ink
import com.anyfree.wlan.ui.Muted
import com.anyfree.wlan.ui.RouterScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AnyFreeTheme { App() }
        }
    }
}

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("首页", Icons.Filled.Home),
    Tab("连接", Icons.Filled.Link),
    Tab("抓包", Icons.Filled.ShowChart),
    Tab("路由器", Icons.Filled.Router)
)

@Composable
private fun App() {
    val context = LocalContext.current
    var selected by remember { mutableIntStateOf(0) }
    var mode by remember {
        mutableStateOf(
            if (EnginePrefs.modeIsVpn(context)) ConnectMode.VPN else ConnectMode.DIRECT
        )
    }
    val changeMode: (ConnectMode) -> Unit = {
        mode = it
        EnginePrefs.setModeIsVpn(context, it == ConnectMode.VPN)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Background)
    ) {
        AnimatedContent(
            targetState = selected,
            transitionSpec = {
                val direction = if (targetState > initialState) 1 else -1
                (slideInHorizontally { it / 8 * direction } + fadeIn()) togetherWith
                    (slideOutHorizontally { -it / 8 * direction } + fadeOut())
            },
            label = "page"
        ) { page ->
            when (page) {
                0 -> HomeScreen(mode, changeMode)
                1 -> ConnectScreen(mode, changeMode)
                2 -> CaptureScreen()
                else -> RouterScreen()
            }
        }

        FloatingTabBar(
            selected = selected,
            onSelect = { selected = it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        )
    }
}

@Composable
private fun FloatingTabBar(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color.White.copy(alpha = 0.94f),
        shadowElevation = 10.dp,
        modifier = modifier
    ) {
        Row(Modifier.padding(6.dp)) {
            tabs.forEachIndexed { index, tab ->
                val isSelected = index == selected
                Surface(
                    onClick = { onSelect(index) },
                    shape = RoundedCornerShape(999.dp),
                    color = if (isSelected) Ink else Color.Transparent
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            tab.icon,
                            contentDescription = tab.label,
                            tint = if (isSelected) Color.White else Muted,
                            modifier = Modifier.size(20.dp)
                        )
                        if (isSelected) {
                            Text(
                                " ${tab.label}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }
}
