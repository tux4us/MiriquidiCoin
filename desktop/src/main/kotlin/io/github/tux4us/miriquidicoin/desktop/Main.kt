package io.github.tux4us.miriquidicoin.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.tux4us.miriquidicoin.AppContainer
import io.github.tux4us.miriquidicoin.BuildInfo
import io.github.tux4us.miriquidicoin.ui.AppViewModel
import io.github.tux4us.miriquidicoin.ui.nav.AppRoot
import io.github.tux4us.miriquidicoin.ui.theme.MiriquidiTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

/** Alles, was nach dem Öffnen des Tresors gebraucht wird. */
class Session(dir: File, vault: KeyVault, executable: String?) {
    val scheduler = DesktopScheduler(SystemdTimer(executable))
    val container = AppContainer(DesktopPlatform(dir, vault, scheduler)).also { scheduler.container = it }
}

fun main(args: Array<String>) {
    BuildInfo.set(System.getProperty("mq.versionName") ?: "dev", System.getProperty("mq.versionCode")?.toLongOrNull() ?: 0)
    val dir = defaultDataDir()
    val executable: String? = System.getProperty("jpackage.app-path")
    if ("--background" in args) exitProcess(runBackground(dir, executable))
    // Eigener Name, damit KDE Fenster und Startmenü-Eintrag zusammenbringt
    runCatching {
        val toolkit = java.awt.Toolkit.getDefaultToolkit()
        toolkit.javaClass.getDeclaredField("awtAppClassName").apply { isAccessible = true }.set(toolkit, "MiriquidiCoin")
    }
    runWindow(dir, executable)
}

/** Einmaliger Lauf ohne Fenster, gestartet vom systemd-Timer. */
private fun runBackground(dir: File, executable: String?): Int {
    if (!File(dir, "vault.properties").exists()) return 0 // noch nicht eingerichtet
    val lock = InstanceLock.tryAcquire(dir) ?: return 0 // Fenster ist offen und erledigt die Aufgaben selbst
    lock.use {
        val vault = KeyVault(dir, SecretServiceWallet())
        val state = vault.open()
        if (state != KeyVault.State.Ready) { System.err.println("Hintergrundlauf übersprungen: $state"); return 0 }
        return if (runBlocking { Session(dir, vault, executable).scheduler.runDue() }) 0 else 1
    }
}

private sealed interface Screen {
    data object Opening : Screen
    data class Vault(val state: KeyVault.State) : Screen
    data object Locked : Screen
    data class Fatal(val message: String) : Screen
    data object App : Screen
}

private fun runWindow(dir: File, executable: String?) = application {
    val scope = rememberCoroutineScope()
    val windowState = rememberWindowState(size = DpSize(1120.dp, 860.dp))
    var screen by remember { mutableStateOf<Screen>(Screen.Opening) }
    var wrongPassword by remember { mutableStateOf(false) }
    var instance by remember { mutableStateOf<InstanceLock?>(null) }
    var vault by remember { mutableStateOf<KeyVault?>(null) }
    var session by remember { mutableStateOf<Session?>(null) }
    var vm by remember { mutableStateOf<AppViewModel?>(null) }

    fun enterApp(locked: Boolean) {
        val s = Session(dir, vault!!, executable)
        session = s
        if (locked && s.container.settings.current.lockEnabled) { screen = Screen.Locked; return }
        screen = Screen.App
    }
    suspend fun openVault() {
        screen = Screen.Opening
        val v = vault ?: withContext(Dispatchers.IO) { KeyVault(dir, SecretServiceWallet()) }.also { vault = it }
        when (val st = withContext(Dispatchers.IO) { v.open() }) {
            KeyVault.State.Ready -> enterApp(locked = true)
            else -> screen = Screen.Vault(st)
        }
    }

    LaunchedEffect(Unit) {
        // Läuft gerade der Hintergrund-Sync, kurz warten statt abzubrechen
        repeat(30) {
            instance = instance ?: withContext(Dispatchers.IO) { InstanceLock.tryAcquire(dir) }
            if (instance != null) return@repeat
            delay(500)
        }
        if (instance == null) screen = Screen.Fatal("MiriquidiCoin läuft schon, oder der Hintergrund-Sync ist noch beschäftigt. Bitte das offene Fenster benutzen oder es gleich noch einmal versuchen.")
        else openVault()
    }

    LaunchedEffect(session, screen == Screen.App) {
        val s = session ?: return@LaunchedEffect
        if (screen != Screen.App || vm != null) return@LaunchedEffect
        val model = AppViewModel(s.container)
        vm = model
        s.scheduler.onFinished = { scope.launch { model.onResume() } }
        s.scheduler.apply(s.container.settings.current)
        s.scheduler.start()
    }

    // Wie unter Android: nach 60 s im Hintergrund (hier: minimiert) wieder sperren
    LaunchedEffect(windowState.isMinimized) {
        if (windowState.isMinimized) { delay(60_000); if (screen == Screen.App && session?.container?.settings?.current?.lockEnabled == true) screen = Screen.Locked }
    }

    fun unlock(password: CharArray) {
        wrongPassword = false
        val before = screen
        screen = Screen.Opening
        scope.launch {
            val ok = withContext(Dispatchers.Default) { try { vault!!.unlock(password) } finally { password.fill(' ') } }
            wrongPassword = !ok
            when {
                !ok -> screen = before
                session == null -> enterApp(locked = false)
                else -> screen = Screen.App
            }
        }
    }

    Window(onCloseRequest = ::exitApplication, state = windowState, title = "MiriquidiCoin", icon = painterResource("icon.png")) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension(420, 560) }
        MiriquidiTheme {
            when (val s = screen) {
                Screen.App -> vm?.let { AppRoot(it, session!!.container.supportPrompt) } ?: OpeningScreen()
                Screen.Opening -> OpeningScreen()
                Screen.Locked -> PasswordScreen("Gesperrt", null, wrongPassword, ::unlock)
                is Screen.Fatal -> MessageScreen(s.message, listOf("Beenden" to ::exitApplication))
                is Screen.Vault -> when (val st = s.state) {
                    KeyVault.State.Ready -> OpeningScreen()
                    KeyVault.State.NeedsPassword -> PasswordScreen("App-Passwort eingeben", null, wrongPassword, ::unlock)
                    is KeyVault.State.NeedsNewPassword -> NewVaultScreen(
                        st.reason, onRetry = { scope.launch { openVault() } },
                        onPassword = { pw ->
                            screen = Screen.Opening
                            scope.launch {
                                withContext(Dispatchers.Default) { try { vault!!.createWithPassword(pw) } finally { pw.fill(' ') } }
                                enterApp(locked = false)
                            }
                        },
                    )
                    is KeyVault.State.WalletUnavailable -> WalletProblemScreen(
                        st.reason, onRetry = { scope.launch { openVault() } },
                        onStartOver = {
                            scope.launch {
                                withContext(Dispatchers.IO) { setAside(dir) }
                                instance?.close(); instance = withContext(Dispatchers.IO) { InstanceLock.tryAcquire(dir) }
                                vault = null
                                openVault()
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Neu einrichten löscht nichts: Der alte Datenordner wird nur umbenannt. */
internal fun setAside(dir: File): File {
    val target = File(dir.parentFile, "${dir.name}.alt-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now()))
    java.nio.file.Files.move(dir.toPath(), target.toPath())
    return target
}
