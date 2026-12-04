package com.zenoue.autosideload.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * Android Auto entry point (Car App Library, templated UI). Android Auto only lists it when ASL itself
 * was installed with Google Play as the installer - see "Show ASL on Android Auto" on the phone.
 */
class AslCarAppService : CarAppService() {
    // Personal sideloaded tool: accept every host (Android Auto, emulator DHU)
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = HomeScreen(carContext)
    }
}
