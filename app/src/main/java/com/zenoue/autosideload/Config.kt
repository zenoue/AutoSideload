package com.zenoue.autosideload

import android.content.Context

/** Settings, stored privately inside the app. */
class Config(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("asl", Context.MODE_PRIVATE)

    // Wireless ADB (after pairing)
    var adbPort: Int get() = sp.getInt("adbPort", 0); set(v) = sp.edit().putInt("adbPort", v).apply()
    var paired: Boolean get() = sp.getBoolean("paired", false); set(v) = sp.edit().putBoolean("paired", v).apply()
    /** Classic TCP port 5555 mode (no Wi-Fi needed) is enabled - the app tries 127.0.0.1:5555 first. */
    var tcpMode: Boolean get() = sp.getBoolean("tcpMode", false); set(v) = sp.edit().putBoolean("tcpMode", v).apply()

    /** Install with Google Play as the installer package, so Android Auto accepts Car App Library apps. */
    var playInstaller: Boolean get() = sp.getBoolean("playInstaller", true); set(v) = sp.edit().putBoolean("playInstaller", v).apply()

    /** SAF tree URI of the folder that holds APK files (listed on the phone and in the car). */
    var folderUri: String? get() = sp.getString("folderUri", null); set(v) = sp.edit().putString("folderUri", v).apply()

    /** Individually picked files (persisted content URIs), newest first. */
    var recent: List<String>
        get() = sp.getString("recent", "")!!.split('\n').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("recent", v.take(MAX_RECENT).joinToString("\n")).apply()

    fun addRecent(uri: String) { recent = listOf(uri) + recent.filter { it != uri } }
    fun removeRecent(uri: String) { recent = recent.filter { it != uri } }

    companion object {
        const val MAX_RECENT = 12
        const val PLAY_STORE = "com.android.vending"
    }
}
