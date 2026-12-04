package com.zenoue.autosideload

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.net.Uri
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
        return start(item.name) { doInstall(app, item, play) }
    }

    private fun doInstall(app: Context, item: ApkItem, play: Boolean): Installer.Outcome {
        val r = Installer.install(app, item, play) { done, total ->
            val pct = if (total > 0) done.toFloat() / total else -1f
            set(State(true, item.name, L.t("Đang gửi ", "Sending ") + ApkFiles.humanSize(done) + " / " + ApkFiles.humanSize(total), null, pct))
        }
        // installed -> the copy inside ASL is no longer needed (files in the user's folder are left alone)
        if (r.ok && item.file != null) item.file.delete()
        return r
    }

    /**
     * Copies picked / shared files into ASL; with a single file (or [installAfter]) installs it right away.
     * The copy is deleted after a successful install.
     */
    fun import(ctx: Context, uris: List<Uri>, installAfter: Boolean): Boolean {
        val app = ctx.applicationContext
        val play = Config(app).playInstaller
        return start(L.t("Sao chép APK", "Copying APK")) {
            val copied = ArrayList<ApkItem>()
            var skipped = 0
            for ((i, uri) in uris.withIndex()) {
                val label = L.t("Sao chép", "Copying") + if (uris.size > 1) " ${i + 1}/${uris.size}" else ""
                val item = runCatching {
                    ApkFiles.import(app, uri) { done, total ->
                        set(State(true, label, ApkFiles.humanSize(done) + " / " + ApkFiles.humanSize(total), null,
                            if (total > 0) done.toFloat() / total else -1f))
                    }
                }.getOrNull()
                if (item == null) skipped++ else copied += item
            }
            val skipNote = if (skipped > 0) L.t(" · bỏ qua $skipped file không đọc được / không phải APK", " · skipped $skipped unreadable / non-APK file(s)") else ""
            if (installAfter && copied.size == 1) {
                set(State(true, copied[0].name, L.t("Đang kết nối ADB…", "Connecting ADB…")))
                val r = doInstall(app, copied[0], play)
                Installer.Outcome(r.ok, r.message + skipNote)
            } else Installer.Outcome(copied.isNotEmpty(),
                L.t("Đã sao chép ${copied.size} file – chọn file để cài", "Copied ${copied.size} file(s) – pick one to install") + skipNote)
        }
    }

    /** Deletes a copy inside ASL without installing it. */
    fun deleteCopy(item: ApkItem) { item.file?.delete() }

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
