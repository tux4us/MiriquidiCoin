package io.github.tux4us.miriquidicoin.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.swing.JFileChooser
import javax.swing.JOptionPane

/** Dateidialoge: unter KDE die gewohnten über kdialog, sonst zenity, sonst der einfache Java-Dialog. */
object FileDialogs {
    private const val TITLE = "MiriquidiCoin"
    @Volatile private var lastDir: String = System.getProperty("user.home")

    private fun installed(tool: String) =
        System.getenv("PATH").orEmpty().split(File.pathSeparator).any { it.isNotEmpty() && File(it, tool).canExecute() }

    suspend fun open(): String? = pick(
        listOf("kdialog", "--title", TITLE, "--getopenfilename", lastDir),
        listOf("zenity", "--file-selection", "--title=$TITLE", "--filename=$lastDir/"),
    ) { if (it.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) it.selectedFile.path else null }

    suspend fun save(name: String): String? {
        val target = File(lastDir, name.replace('/', '_'))
        return pick(
            listOf("kdialog", "--title", TITLE, "--getsavefilename", target.path),
            listOf("zenity", "--file-selection", "--save", "--confirm-overwrite", "--title=$TITLE", "--filename=${target.path}"),
        ) {
            it.selectedFile = target
            if (it.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return@pick null
            val f = it.selectedFile
            if (f.exists() && JOptionPane.showConfirmDialog(null, "${f.name} überschreiben?", TITLE, JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) null else f.path
        }
    }

    suspend fun folder(): String? = pick(
        listOf("kdialog", "--title", TITLE, "--getexistingdirectory", lastDir),
        listOf("zenity", "--file-selection", "--directory", "--title=$TITLE", "--filename=$lastDir/"),
    ) {
        it.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        if (it.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) it.selectedFile.path else null
    }

    private suspend fun pick(kde: List<String>, gtk: List<String>, swing: (JFileChooser) -> String?): String? {
        val command = when {
            installed("kdialog") -> kde
            installed("zenity") -> gtk
            else -> null
        }
        val path = if (command != null) withContext(Dispatchers.IO) { run(command) }
        else withContext(Dispatchers.Main) { swing(JFileChooser(lastDir)) }
        return path?.also { p -> (if (File(p).isDirectory) File(p) else File(p).parentFile)?.let { lastDir = it.path } }
    }

    private fun run(command: List<String>): String? {
        val p = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor(5, TimeUnit.SECONDS)
        return out.takeIf { p.exitValue() == 0 && it.isNotEmpty() }
    }
}
