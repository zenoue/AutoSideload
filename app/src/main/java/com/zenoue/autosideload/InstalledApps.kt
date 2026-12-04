package com.zenoue.autosideload

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

/** User-installed apps, with their installer and whether Android Auto can show them. */
object InstalledApps {
    data class Info(val pkg: String, val label: String, val installer: String?, val carApp: Boolean, val mediaApp: Boolean) {
        val fromPlay: Boolean get() = installer == Config.PLAY_STORE
    }

    fun installerOf(ctx: Context, pkg: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(pkg).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(pkg)
    } catch (_: Throwable) { null }

    private fun servicePackages(pm: PackageManager, action: String): Set<String> =
        pm.queryIntentServices(Intent(action), 0).map { it.serviceInfo.packageName }.toSet()

    /** Apps for Android Auto first (Car App Library, then media), not yet from Play first. */
    fun list(ctx: Context): List<Info> {
        val pm = ctx.packageManager
        val car = servicePackages(pm, "androidx.car.app.CarAppService")
        val media = servicePackages(pm, "android.media.browse.MediaBrowserService")
        return pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || it.packageName in car }
            .map {
                val autoMeta = it.metaData?.containsKey("com.google.android.gms.car.application") == true
                Info(it.packageName, pm.getApplicationLabel(it).toString(), installerOf(ctx, it.packageName),
                    it.packageName in car || (autoMeta && it.packageName !in media), it.packageName in media)
            }
            .sortedWith(compareBy<Info>({ !(it.carApp || it.mediaApp) }, { it.fromPlay }, { it.label.lowercase() }))
    }
}
