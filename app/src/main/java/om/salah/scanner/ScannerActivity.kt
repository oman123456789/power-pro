package om.salah.scanner

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

val Paper = Color(0xFFF6F4EE)
val Ink = Color(0xFF14302B)
val Muted = Color(0xFF5E6B67)
val Line = Color(0xFFE4DFD3)
val Gold = Color(0xFFE9B865)
val GoldDeep = Color(0xFF8A5A12)
val Tint = Color(0xFFEAE6DB)
val Warn = Color(0xFFFBF3E3)
val Good = Color(0xFF1F7A55)

sealed interface Screen {
    data object Home : Screen
    data object Camera : Screen
    data object Queue : Screen
    data class Result(val id: String) : Screen
}

class ScannerActivity : ComponentActivity() {
    private var screen by mutableStateOf<Screen>(Screen.Home)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Store.load(this)
        ArabicModel.ready(this)
        if (Store.nextPending() != null) Extract.start(this)
        handleShare(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Ink, background = Paper, surface = Color.White)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val s = screen
                    BackHandler(s != Screen.Home) { screen = Screen.Home }
                    when (s) {
                        Screen.Home -> HomeScreen(go = { screen = it })
                        Screen.Camera -> CameraScreen(onDone = { id -> screen = if (id != null) Screen.Queue else Screen.Home })
                        Screen.Queue -> QueueScreen(go = { screen = it })
                        is Screen.Result -> ResultScreen(s.id, back = { screen = Screen.Home })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** صور أو PDF مُشاركة من تطبيق آخر. */
    private fun handleShare(i: Intent?) {
        val uris: List<Uri> = when (i?.action) {
            Intent.ACTION_SEND -> listOfNotNull(if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        lifecycleScope.launch { Importer.mixed(this@ScannerActivity, uris); screen = Screen.Queue }
    }
}
