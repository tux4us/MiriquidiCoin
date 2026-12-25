package io.github.tux4us.miriquidicoin

import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.tux4us.miriquidicoin.security.AppLock
import io.github.tux4us.miriquidicoin.ui.AppViewModel
import io.github.tux4us.miriquidicoin.ui.components.GlassBackground
import io.github.tux4us.miriquidicoin.ui.nav.AppRoot
import io.github.tux4us.miriquidicoin.ui.theme.MiriquidiTheme
import io.github.tux4us.miriquidicoin.ui.theme.MqColors

/** FragmentActivity (statt ComponentActivity), weil BiometricPrompt sie benötigt. Compose funktioniert unverändert. */
class MainActivity : FragmentActivity() {
    private val container get() = (application as MiriquidiApp).container
    private val settings get() = container.settings
    private var locked by mutableStateOf(false)
    private var lockError by mutableStateOf<String?>(null)
    private var stoppedAt = 0L
    private var prompting = false
    private var autoPrompted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        locked = settings.current.lockEnabled
        setContent {
            MiriquidiTheme {
                if (locked) LockScreen(lockError) { unlock() } else AppRoot(viewModel { AppViewModel(container) }, container.supportPrompt)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Bildschirmschutz: keine Screenshots, keine Vorschau in der App-Übersicht
        if (settings.current.secureScreen) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (locked && !autoPrompted) { autoPrompted = true; unlock() }
    }

    override fun onStart() {
        super.onStart()
        // Nach mehr als 60 s im Hintergrund wieder sperren
        if (settings.current.lockEnabled && stoppedAt > 0 && SystemClock.elapsedRealtime() - stoppedAt > 60_000 && !prompting) {
            locked = true; autoPrompted = false
        }
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = SystemClock.elapsedRealtime()
    }

    private fun unlock() {
        if (prompting) return
        if (!AppLock.isAvailable(this)) { locked = false; return } // Keine Sperre am Gerät eingerichtet: nicht aussperren
        prompting = true
        AppLock.prompt(
            this,
            onSuccess = { prompting = false; locked = false; lockError = null },
            onError = { prompting = false; lockError = it },
        )
    }
}

@Composable
private fun LockScreen(error: String?, onUnlock: () -> Unit) {
    GlassBackground {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("MiriquidiCoin", style = MaterialTheme.typography.headlineSmall, color = MqColors.TextPrimary)
            Text("Gesperrt", style = MaterialTheme.typography.bodyLarge, color = MqColors.TextSecondary)
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MqColors.Loss) }
            Button(onClick = onUnlock, colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background)) {
                Text("Entsperren")
            }
        }
    }
}
