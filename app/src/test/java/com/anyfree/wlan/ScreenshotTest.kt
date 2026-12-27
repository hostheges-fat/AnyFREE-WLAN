package com.anyfree.wlan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.anyfree.wlan.ui.AnyFreeTheme
import com.anyfree.wlan.ui.Background
import com.anyfree.wlan.ui.CaptureScreen
import com.anyfree.wlan.ui.ConnectMode
import com.anyfree.wlan.ui.ConnectScreen
import com.anyfree.wlan.ui.HomeScreen
import com.anyfree.wlan.ui.RouterScreen
import org.junit.Rule
import org.junit.Test

/** JVM 渲染四页截图，agent 自己看实际 UI。产物在 app/build/paparazzi/ */
class ScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_6,
        theme = "android:Theme.Material.NoActionBar"
    )

    private fun shot(content: @androidx.compose.runtime.Composable () -> Unit) {
        paparazzi.snapshot {
            AnyFreeTheme {
                Box(Modifier.fillMaxSize().background(Background)) { content() }
            }
        }
    }

    @Test fun home() = shot { HomeScreen(ConnectMode.DIRECT) {} }
    @Test fun connect() = shot { ConnectScreen(ConnectMode.VPN) {} }
    @Test fun capture() = shot { CaptureScreen() }
    @Test fun router() = shot { RouterScreen() }
}
