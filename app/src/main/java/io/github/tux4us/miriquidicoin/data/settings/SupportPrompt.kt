package io.github.tux4us.miriquidicoin.data.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.github.tux4us.miriquidicoin.BuildInfo

/**
 * Merkt sich, für welche App-Version der Buy-Me-a-Coffee-Hinweis schon gezeigt wurde.
 * Er erscheint einmal, sobald sich versionName oder versionCode (app/build.gradle.kts) ändert,
 * nicht bei einer Neuinstallation derselben Version (z. B. "Run" aus Android Studio) und nicht bei der Erstinstallation.
 */
class SupportPrompt(private val context: Context) {
    private val prefs = context.getSharedPreferences("mq_support", Context.MODE_PRIVATE)

    private fun isFirstInstall(): Boolean {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") pm.getPackageInfo(context.packageName, 0)
        return info.firstInstallTime == info.lastUpdateTime
    }

    /** true, wenn der Hinweis jetzt gezeigt werden soll. Markiert ihn dabei sofort als gezeigt (einmalig je Version). */
    fun consumeShouldShow(): Boolean = runCatching {
        val marker = "${BuildInfo.VERSION_NAME} (${BuildInfo.VERSION_CODE})"
        val seen = prefs.getString(KEY_SEEN, null)
        if (seen == marker) return false
        prefs.edit().putString(KEY_SEEN, marker).apply()
        !(seen == null && isFirstInstall())
    }.getOrDefault(false)

    companion object {
        const val URL = "https://buymeacoffee.com/tux4us"
        private const val KEY_SEEN = "seenVersion"
    }
}
