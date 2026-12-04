package com.zenoue.autosideload

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * One ADB job at a time (install / reinstall / connect), shared by the phone screen and the car screen,
 * so both show the same progress.
 */
object Jobs {
    data class State(val busy: Boolean, val title: String, val detail: String, val ok: Boolean? = null, val progress: Float = -1f)

    @Volatile var state = State(false, "", ""); private set
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()

    fun listen(l: () -> Unit) { synchronized(listeners) { listeners += l } }
    fun unlisten(l: () -> Unit) { synchronized(listeners) { listeners -= l } }

    private fun set(s: State) {
        state = s
        val ls = synchronized(listeners) { listeners.toList() }
        main.post { ls.forEach { it() } }
    }

    fun clear() { if (!state.busy) set(State(false, "", "")) }

    /** Runs [work] in the background unless a job is already running. Returns false when busy. */
    private fun start(title: String, work: () -> Installer.Outcome): Boolean {
        if (state.busy) return false
        set(State(true, title, L.t("Đang kết nối ADB…", "Connecting ADB…")))
        io.execute {
            val r = try { work() } catch (t: Throwable) { Installer.Outcome(false, t.message ?: t.toString()) }
            set(State(false, title, r.message, r.ok))
        }
        return true
    }

    fun install(ctx: Context, item: ApkItem): Boolean {
        val app = ctx.applicationContext
        val play = Config(app).playInstaller
        return start(item.name) {
            Installer.install(app, item, play) { done, total ->
                val pct = if (total > 0) done.toFloat() / total else -1f
                set(State(true, item.name, L.t("Đang gửi ", "Sending ") + ApkFiles.humanSize(done) + " / " + ApkFiles.humanSize(total), null, pct))
            }
        }
    }

    fun reinstallAsPlay(ctx: Context, pkg: String, label: String): Boolean {
        val app = ctx.applicationContext
        return start(label) {
            set(State(true, label, L.t("Đang cài lại với nguồn Google Play…", "Reinstalling with Google Play as the source…")))
            Installer.reinstallAsPlay(app, pkg)
        }
    }

    fun connect(ctx: Context): Boolean {
        val app = ctx.applicationContext
        return start(L.t("Kết nối ADB", "Connect ADB")) {
            if (AdbLink.ensure(app)) Installer.Outcome(true, AdbLink.state(app))
            else Installer.Outcome(false, Adb.lastError ?: L.t("Không kết nối được", "Could not connect"))
        }
    }
}
