package com.zenoue.autosideload

import android.app.Application
import org.conscrypt.Conscrypt
import java.security.Security

/**
 * Installs the bundled Conscrypt as the first security provider (TLS 1.3 + exported keying material
 * for wireless ADB pairing; unlike the platform's hidden Conscrypt it is not blocked for apps).
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        try { Security.insertProviderAt(Conscrypt.newProvider(), 1) } catch (_: Throwable) { }
    }
}
