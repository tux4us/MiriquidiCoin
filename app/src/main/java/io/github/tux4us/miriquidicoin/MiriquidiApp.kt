package io.github.tux4us.miriquidicoin

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import io.github.tux4us.miriquidicoin.platform.AndroidPlatform

class MiriquidiApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        runCatching { ownPackageInfo().let { BuildInfo.set(it.versionName ?: "?", it.longVersionCode) } }
        container = AppContainer(AndroidPlatform(this))
        container.platform.scheduler.apply(container.settings.current)
    }
}

fun Context.ownPackageInfo(): PackageInfo =
    if (Build.VERSION.SDK_INT >= 33) packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
    else @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0)
