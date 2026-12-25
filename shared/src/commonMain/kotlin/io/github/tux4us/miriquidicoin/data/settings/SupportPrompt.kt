package io.github.tux4us.miriquidicoin.data.settings

import io.github.tux4us.miriquidicoin.BuildInfo
import io.github.tux4us.miriquidicoin.platform.Platform

/**
 * Merkt sich, für welche App-Version der Buy-Me-a-Coffee-Hinweis schon gezeigt wurde.
 * Er erscheint einmal, sobald sich versionName oder versionCode (gradle.properties) ändert,
 * nicht bei einer Neuinstallation derselben Version (z. B. "Run" aus Android Studio) und nicht bei der Erstinstallation.
 */
class SupportPrompt(private val platform: Platform) {
    private val prefs = platform.prefs("mq_support")

    /** true, wenn der Hinweis jetzt gezeigt werden soll. Markiert ihn dabei sofort als gezeigt (einmalig je Version). */
    fun consumeShouldShow(): Boolean = runCatching {
        val marker = "${BuildInfo.VERSION_NAME} (${BuildInfo.VERSION_CODE})"
        val seen = prefs.getString(KEY_SEEN, null)
        if (seen == marker) return false
        prefs.edit().putString(KEY_SEEN, marker).apply()
        !(seen == null && platform.isFirstInstall())
    }.getOrDefault(false)

    companion object {
        const val URL = "https://buymeacoffee.com/tux4us"
        private const val KEY_SEEN = "seenVersion"
    }
}
