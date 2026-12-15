package id.berkahtigaputeri.basicpos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import id.berkahtigaputeri.basicpos.navigation.PosNavigation
import id.berkahtigaputeri.basicpos.ui.theme.BerkahPosTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as BerkahPosApplication
        setContent {
            val darkTheme by app.appearancePreferences.isDarkTheme.collectAsStateWithLifecycle(initialValue = false, lifecycle = this@MainActivity.lifecycle)
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            BerkahPosTheme(darkTheme = darkTheme) {
                PosNavigation()
            }
        }
    }
}
