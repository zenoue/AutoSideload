package com.zenoue.autosideload

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Phone screen: ADB setup, pick APKs, install them (optionally as if from Google Play), fix installed apps. */
class MainActivity : Activity() {
    private lateinit var p: Palette
    private lateinit var ui: UiKit
    private lateinit var cfg: Config
    private lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private var jobTitle: TextView? = null
    private var jobDetail: TextView? = null
    private var jobBar: ProgressBar? = null
    private var lastBusy = false
    private val onJob: () -> Unit = { showJob() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        p = Palette(this); ui = UiKit(this, p); cfg = Config(this)
        window.statusBarColor = p.bg; window.navigationBarColor = p.bg
        root = ui.column().apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }
        scroll = ScrollView(this).apply { setBackgroundColor(p.bg); addView(root); isFillViewport = true }
        setContentView(scroll)
        render()
        handleIncoming(intent)
        // reconnect quietly (TCP 5555 / saved port) so the list is ready to install
        if (!Adb.isConnected(this) && (cfg.tcpMode || cfg.adbPort > 0)) io.execute { AdbLink.ensure(this); main.post { render() } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIncoming(intent) }

    override fun onResume() { super.onResume(); Jobs.listen(onJob); showJob() }
    override fun onPause() { super.onPause(); Jobs.unlisten(onJob) }

    /** "Open with ASL" / share an APK from a file manager or browser. */
    private fun handleIncoming(i: Intent?) {
        val uri: Uri = when (i?.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        if (!Jobs.import(this, listOf(uri), installAfter = true)) toast(L.t("Đang bận cài file khác", "Busy installing another file"))
        setIntent(Intent())
    }

    // ---------------------------------------------------------------- rendering

    private fun render() {
        val y = scroll.scrollY
        root.removeAllViews()
        root.addView(header())
        root.addView(jobCard())
        root.addView(installCard())
        root.addView(appsCard())
        root.addView(adbCard())
        root.addView(autoCard())
        showJob()
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun header() = ui.column().apply {
        addView(TextView(this@MainActivity).apply {
            text = "AutoSideload"; textSize = 24f; setTextColor(p.text); typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        addView(ui.muted(L.t("Cài APK qua ADB ngay trên máy · mở được trên Android Auto", "Install APKs through on-device ADB · works on Android Auto")))
        setPadding(0, 0, 0, dp(12))
    }

    private fun jobCard(): LinearLayout {
        val c = ui.card()
        jobTitle = ui.title("")
        jobDetail = ui.body("", p.muted, 13f)
        jobBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        }
        c.addView(jobTitle); c.addView(jobDetail); c.addView(jobBar)
        c.tag = "job"
        return c
    }

    private fun showJob() {
        val s = Jobs.state
        val card = root.findViewWithTag<LinearLayout>("job") ?: return
        card.visibility = if (s.title.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        jobTitle?.text = (when (s.ok) { true -> "✓ "; false -> "✗ "; null -> "" }) + s.title
        jobDetail?.text = s.detail
        jobDetail?.setTextColor(when (s.ok) { true -> p.accent; false -> p.bad; null -> p.muted })
        jobBar?.visibility = if (s.busy) android.view.View.VISIBLE else android.view.View.GONE
        jobBar?.isIndeterminate = s.progress < 0
        if (s.progress >= 0) jobBar?.progress = (s.progress * 1000).toInt()
        val finished = lastBusy && !s.busy
        lastBusy = s.busy  // set BEFORE render(): render() calls showJob() again
        if (finished) render()  // refresh the lists / ADB state after a job
    }

    private fun installCard(): LinearLayout {
        val c = ui.card()
        c.addView(ui.title(L.t("Cài APK", "Install APK")))
        c.addView(switchRow(L.t("Nguồn cài: Google Play", "Installer: Google Play"),
            L.t("Bật để Android Auto chấp nhận app dùng Car App Library. Tắt = cài như ADB bình thường.",
                "On: Android Auto accepts Car App Library apps. Off: a plain ADB install."), cfg.playInstaller) { cfg.playInstaller = it })
        c.addView(ui.button(L.t("Chọn file APK / APKS / XAPK", "Pick an APK / APKS / XAPK file")) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }, REQ_FILE)
        })
        c.addView(ui.button(if (cfg.folderUri == null) L.t("Chọn thư mục chứa APK", "Choose a folder with APKs") else L.t("Đổi thư mục APK", "Change the APK folder"), primary = false) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER)
        })
        cfg.folderUri?.let { c.addView(ui.muted(L.t("Thư mục: ", "Folder: ") + Uri.decode(Uri.parse(it).lastPathSegment ?: it))) }

        val list = ui.column()
        c.addView(list)
        list.addView(ui.muted(L.t("Đang đọc danh sách…", "Loading…")))
        io.execute {
            val items = ApkFiles.list(this)
            main.post {
                list.removeAllViews()
                if (items.isEmpty()) list.addView(ui.muted(L.t("Chưa có file nào. Chọn file hoặc thư mục ở trên.", "No files yet. Pick a file or a folder above.")))
                items.forEach { item ->
                    list.addView(ui.divider())
                    val where = if (item.isCopy) L.t(" · bản sao, tự xoá sau khi cài", " · copy, deleted after install") else L.t(" · trong thư mục", " · in folder")
                    list.addView(itemRow(item.name, ApkFiles.humanSize(item.size) + (if (item.isSplitArchive) " · split" else "") + where,
                        L.t("Cài", "Install"),
                        if (item.isCopy) L.t("Xoá", "Delete") to { Jobs.deleteCopy(item); render() } else null) {
                        if (!Jobs.install(this, item)) toast(L.t("Đang bận", "Busy"))
                    })
                }
            }
        }
        c.addView(ui.muted(L.t("Mẹo: mở file .apk từ trình quản lý file → chọn ASL để cài ngay.", "Tip: open an .apk from a file manager → choose ASL to install it right away.")).apply { setPadding(0, dp(10), 0, 0) })
        return c
    }

    private fun appsCard(): LinearLayout {
        val c = ui.card()
        c.addView(ui.title(L.t("App đã cài", "Installed apps")))
        c.addView(ui.muted(L.t("App cài ngoài Play không hiện trên Android Auto. \"Gán nguồn Play\" cài lại chính app đó (giữ dữ liệu) với nguồn Google Play.",
            "Apps installed outside Play do not show in Android Auto. \"Set Play source\" reinstalls the same app (data kept) with Google Play as the source.")))
        val selfFromPlay = InstalledApps.installerOf(this, packageName) == Config.PLAY_STORE
        c.addView(ui.kv("ASL", if (selfFromPlay) L.t("nguồn Play ✓", "Play source ✓") else L.t("chưa hiện trên Android Auto", "not on Android Auto yet"), if (selfFromPlay) p.accent else p.warn))
        if (!selfFromPlay) c.addView(ui.button(L.t("Cho ASL hiện trên Android Auto", "Show ASL on Android Auto")) {
            toast(L.t("ASL sẽ tự đóng khi cài lại xong – mở lại là được", "ASL closes when the reinstall finishes – just open it again"))
            if (!Jobs.reinstallAsPlay(this, packageName, "ASL")) toast(L.t("Đang bận", "Busy"))
        })
        val list = ui.column(); c.addView(list)
        var showAll = false
        fun fill(apps: List<InstalledApps.Info>) {
            list.removeAllViews()
            val shown = apps.filter { it.pkg != packageName && (showAll || it.carApp || it.mediaApp) }
            if (shown.isEmpty()) list.addView(ui.muted(L.t("Không có app Android Auto nào cài ngoài Play.", "No Android Auto app installed outside Play.")))
            shown.forEach { a ->
                list.addView(ui.divider())
                val kind = when { a.carApp -> "Android Auto"; a.mediaApp -> L.t("Nhạc/media", "Media"); else -> L.t("Thường", "Regular") }
                val src = if (a.fromPlay) L.t("nguồn Play ✓", "Play source ✓") else L.t("nguồn: ", "source: ") + (a.installer ?: "adb / ?")
                list.addView(itemRow(a.label, "$kind · $src", if (a.fromPlay) null else L.t("Gán nguồn Play", "Set Play source")) {
                    if (!Jobs.reinstallAsPlay(this, a.pkg, a.label)) toast(L.t("Đang bận", "Busy"))
                })
            }
            list.addView(ui.button(if (showAll) L.t("Chỉ app Android Auto", "Android Auto apps only") else L.t("Hiện mọi app", "Show all apps"), primary = false) {
                showAll = !showAll; fill(apps)
            })
        }
        io.execute { val apps = InstalledApps.list(this); main.post { fill(apps) } }
        return c
    }

    // ---------------------------------------------------------------- ADB (same flow as Claude-Code-Bridge-ADB)

    private fun adbCard(): LinearLayout {
        val c = ui.card()
        c.addView(ui.title(L.t("Gỡ lỗi không dây (ADB)", "Wireless debugging (ADB)")))
        c.addView(ui.muted(L.t("Cài đặt → Tuỳ chọn nhà phát triển → Gỡ lỗi không dây (Android 11+). ADB chạy ngay trong app, không cần root, Shizuku hay PC. Nên chia đôi màn hình để vừa xem mã vừa nhập.",
            "Settings → Developer options → Wireless debugging (Android 11+). ADB runs inside the app: no root, Shizuku or PC. Split screen helps you read the code while typing it.")))
        c.addView(ui.kv(L.t("Tình trạng", "State"), AdbLink.state(this), if (Adb.isConnected(this)) p.accent else p.muted))

        c.addView(ui.label(L.t("Bước 1 – Ghép nối (chỉ một lần): \"Ghép nối thiết bị bằng mã ghép nối\"", "Step 1 – Pair (only once): \"Pair device with pairing code\"")))
        val pairPort = ui.field(L.t("cổng ghép nối, vd 41055", "pairing port, e.g. 41055"), "", numeric = true)
        val pairCode = ui.field(L.t("mã ghép nối 6 số", "6-digit pairing code"), "", numeric = true)
        c.addView(pairPort); c.addView(pairCode)
        val pairLog = ui.muted("")
        c.addView(ui.button(L.t("Ghép nối", "Pair")) {
            val port = pairPort.text.toString().trim().toIntOrNull()
            val code = pairCode.text.toString().trim()
            if (port == null || code.length < 6) { toast(L.t("Nhập cổng và mã 6 số", "Enter the port and the 6-digit code")); return@button }
            pairLog.text = L.t("Đang ghép nối…", "Pairing…")
            io.execute {
                val ok = Adb.pair(this, "127.0.0.1", port, code)
                if (ok) cfg.paired = true
                main.post { pairLog.text = if (ok) L.t("✓ Ghép nối xong — làm tiếp Bước 2", "✓ Paired — continue with Step 2") else "✗ ${Adb.lastError}" }
            }
        })
        c.addView(pairLog)

        c.addView(ui.label(L.t("Bước 2 – Kết nối: \"Địa chỉ IP và cổng\" trên màn hình Gỡ lỗi không dây", "Step 2 – Connect: \"IP address & Port\" on the Wireless debugging screen")))
        val conPort = ui.field(L.t("cổng kết nối, vd 37219", "connect port, e.g. 37219"), if (cfg.adbPort > 0) cfg.adbPort.toString() else "", numeric = true)
        c.addView(conPort)
        val conLog = ui.muted("")
        c.addView(ui.button(L.t("Kết nối", "Connect"), primary = !Adb.isConnected(this)) {
            val port = conPort.text.toString().trim().toIntOrNull()
            if (port == null) { toast(L.t("Nhập cổng kết nối", "Enter the connect port")); return@button }
            cfg.adbPort = port; conLog.text = L.t("Đang kết nối…", "Connecting…")
            io.execute {
                val ok = Adb.connect(this, "127.0.0.1", port)
                if (ok) cfg.paired = true
                main.post { if (ok) render() else conLog.text = "✗ ${Adb.lastError}" }
            }
        })
        if (Build.VERSION.SDK_INT >= 30) c.addView(ui.button(L.t("Tự dò cổng (mDNS)", "Find the port (mDNS)"), primary = false) {
            conLog.text = L.t("Đang dò…", "Searching…")
            io.execute {
                val ok = Adb.autoConnect(this)
                if (ok) cfg.paired = true
                main.post { if (ok) render() else conLog.text = "✗ ${Adb.lastError}" }
            }
        })
        if (Adb.isConnected(this)) c.addView(ui.button(L.t("Ngắt ADB", "Disconnect ADB"), primary = false) { Adb.disconnect(this); render() })
        c.addView(conLog)
        noWifiSection(c)
        c.addView(ui.button(L.t("Mở Tuỳ chọn nhà phát triển", "Open Developer options"), primary = false) {
            try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } catch (_: Exception) { toast(L.t("Không mở được", "Could not open it")) }
        })
        return c
    }

    /**
     * Android only keeps wireless debugging on while on Wi-Fi - in the car the phone usually is not.
     * `tcpip:5555` makes adbd also listen on 127.0.0.1:5555, independent of Wi-Fi, until the phone reboots.
     */
    private fun noWifiSection(c: LinearLayout) {
        c.addView(ui.divider())
        c.addView(ui.label(L.t("ADB không cần Wi‑Fi (nên bật để dùng trong xe)", "ADB without Wi‑Fi (recommended for the car)")))
        c.addView(ui.muted(L.t("Bấm \"Bật\" một lần khi ADB đang kết nối: adbd mở cổng ${Adb.TCP_PORT} ngay trên máy, tắt Wi‑Fi / dùng 4G vẫn cài được cho tới khi khởi động lại điện thoại. Lần đầu máy hỏi \"Cho phép gỡ lỗi USB?\" → tích Luôn cho phép → Cho phép.",
            "Tap \"Enable\" once while ADB is connected: adbd opens port ${Adb.TCP_PORT} on the phone, so installs keep working with Wi‑Fi off / on mobile data until the phone reboots. The first time the phone asks \"Allow USB debugging?\" → tick Always allow → Allow.")))
        val portLabel = ui.body(L.t("Cổng ${Adb.TCP_PORT}: đang kiểm tra…", "Port ${Adb.TCP_PORT}: checking…"), p.muted, 13f)
        c.addView(portLabel)
        io.execute {
            val open = Adb.tcpPortOpen()
            main.post {
                portLabel.text = L.t("Cổng ${Adb.TCP_PORT}: ", "Port ${Adb.TCP_PORT}: ") + if (open) L.t("đang mở", "open") else L.t("đóng", "closed")
                portLabel.setTextColor(if (open) p.accent else p.muted)
            }
        }
        val log = ui.muted("")
        c.addView(ui.button(L.t("Bật ADB không cần Wi‑Fi", "Enable ADB without Wi‑Fi"), primary = Adb.isConnected(this) && !cfg.tcpMode) {
            if (!Adb.isConnected(this)) { toast(L.t("Cần kết nối ADB trước (Bước 1–2, đang có Wi‑Fi)", "Connect ADB first (Steps 1–2, while on Wi‑Fi)")); return@button }
            log.text = L.t("Đang chuyển adbd sang cổng ${Adb.TCP_PORT}…", "Switching adbd to port ${Adb.TCP_PORT}…")
            io.execute {
                val msg = try { Adb.enableTcpip(this) } catch (t: Throwable) { "✗ ${t.message ?: t}" }
                main.post { log.text = L.t("$msg\nĐang nối 127.0.0.1:${Adb.TCP_PORT} – nếu máy hỏi, bấm Cho phép…", "$msg\nConnecting to 127.0.0.1:${Adb.TCP_PORT} – tap Allow if the phone asks…") }
                Thread.sleep(1500)
                val ok = Adb.connectTcp(this)
                if (ok) cfg.tcpMode = true
                else if (cfg.adbPort > 0) Adb.connect(this, "127.0.0.1", cfg.adbPort)
                main.post { if (ok) render() else log.text = "✗ ${Adb.lastError}" }
            }
        })
        c.addView(ui.button(L.t("Kết nối không cần Wi‑Fi (127.0.0.1:${Adb.TCP_PORT})", "Connect without Wi‑Fi (127.0.0.1:${Adb.TCP_PORT})"), primary = false) {
            log.text = L.t("Đang nối 127.0.0.1:${Adb.TCP_PORT}…", "Connecting to 127.0.0.1:${Adb.TCP_PORT}…")
            io.execute {
                if (Adb.isConnected(this)) Adb.disconnect(this)
                val ok = Adb.connectTcp(this, attempts = 2)
                if (ok) cfg.tcpMode = true
                main.post { if (ok) render() else log.text = "✗ ${Adb.lastError}" }
            }
        })
        if (cfg.tcpMode) c.addView(ui.button(L.t("Tắt cổng ${Adb.TCP_PORT}", "Close port ${Adb.TCP_PORT}"), primary = false) {
            cfg.tcpMode = false
            if (!Adb.isConnected(this)) { render(); return@button }
            io.execute {
                try { Adb.disableTcpip(this) } catch (_: Throwable) { }
                main.post { toast(L.t("Đã tắt cổng ${Adb.TCP_PORT}", "Port ${Adb.TCP_PORT} closed")); render() }
            }
        })
        c.addView(log)
        c.addView(ui.muted(L.t("Cổng ${Adb.TCP_PORT} nghe trên mọi mạng của máy; máy lạ vẫn phải được bạn bấm Cho phép mới vào được. Tắt cổng khi dùng Wi‑Fi công cộng.",
            "Port ${Adb.TCP_PORT} listens on every network of the phone; an unknown device still needs you to tap Allow. Close the port on public Wi‑Fi.")))
    }

    private fun autoCard(): LinearLayout {
        val c = ui.card()
        c.addView(ui.title("Android Auto"))
        c.addView(ui.body(L.t(
            "1. Bấm \"Cho ASL hiện trên Android Auto\" ở trên (cài lại ASL với nguồn Play).\n" +
            "2. Android Auto → Cài đặt → bấm \"Phiên bản\" 10 lần → menu ⋮ → Cài đặt nhà phát triển → bật \"Nguồn không xác định\".\n" +
            "3. Android Auto → Tuỳ chỉnh trình chạy → tích ASL.\n" +
            "4. Trong xe: mở ASL → chọn file trong thư mục APK để cài. Chọn thư mục APK trước trên điện thoại.\n" +
            "5. App cài bằng ASL (bật Nguồn cài: Google Play) sẽ hiện trên Android Auto như app từ Play.",
            "1. Tap \"Show ASL on Android Auto\" above (reinstalls ASL with Play as the source).\n" +
            "2. Android Auto → Settings → tap \"Version\" 10 times → ⋮ menu → Developer settings → enable \"Unknown sources\".\n" +
            "3. Android Auto → Customize launcher → tick ASL.\n" +
            "4. In the car: open ASL → pick a file from the APK folder to install it. Choose the APK folder on the phone first.\n" +
            "5. Apps installed by ASL (Installer: Google Play on) show in Android Auto like apps from Play."), p.text, 13.5f))
        return c
    }

    // ---------------------------------------------------------------- helpers

    private fun itemRow(title: String, sub: String, action: String?, extra: Pair<String, () -> Unit>? = null, onClick: () -> Unit) = ui.row().apply {
        setPadding(0, dp(4), 0, dp(4))
        val texts = ui.column()
        texts.addView(ui.body(title).apply { maxLines = 2 })
        texts.addView(ui.muted(sub))
        addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (action != null) addView(ui.button(action, primary = false, onClick).apply {
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
            minimumHeight = dp(38); setPadding(dp(14), 0, dp(14), 0)
        })
        if (extra != null) addView(ui.button(extra.first, primary = false, extra.second).apply {
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) }
            minimumHeight = dp(38); setPadding(dp(12), 0, dp(12), 0)
        })
    }

    private fun switchRow(title: String, sub: String, on: Boolean, change: (Boolean) -> Unit) = ui.row().apply {
        val texts = ui.column()
        texts.addView(ui.body(title))
        texts.addView(ui.muted(sub))
        addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        addView(Switch(this@MainActivity).apply {
            isChecked = on; gravity = Gravity.END
            setOnCheckedChangeListener { _: CompoundButton, v: Boolean -> change(v) }
        })
    }

    @Deprecated("Activity result API from the platform")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
        if (res != RESULT_OK || data == null) return
        when (req) {
            REQ_FILE -> {
                val uris = buildList {
                    data.data?.let { add(it) }
                    data.clipData?.let { cd -> for (i in 0 until cd.itemCount) add(cd.getItemAt(i).uri) }
                }.distinct()
                // copied into ASL (one file: installed right away); the copy is deleted after a successful install
                if (uris.isNotEmpty() && !Jobs.import(this, uris, installAfter = uris.size == 1)) toast(L.t("Đang bận", "Busy"))
            }
            REQ_FOLDER -> data.data?.let { ApkFiles.persist(this, it); cfg.folderUri = it.toString(); render() }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_FILE = 1
        private const val REQ_FOLDER = 2
    }
}
