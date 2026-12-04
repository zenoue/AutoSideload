package com.zenoue.autosideload.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.zenoue.autosideload.Adb
import com.zenoue.autosideload.AdbLink
import com.zenoue.autosideload.ApkFiles
import com.zenoue.autosideload.ApkItem
import com.zenoue.autosideload.Config
import com.zenoue.autosideload.Jobs
import com.zenoue.autosideload.L
import java.util.concurrent.Executors

/** Car screen: list of APKs in the chosen folder / picked on the phone; tap one to install it. */
class HomeScreen(ctx: CarContext) : Screen(ctx) {
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var items: List<ApkItem>? = null
    private var lastDraw = 0L
    /** Hosts throttle template updates: redraw progress at most once a second, state changes at once. */
    private val onJob: () -> Unit = {
        val now = System.currentTimeMillis()
        if (!Jobs.state.busy || now - lastDraw > 1000) { lastDraw = now; invalidate() }
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { Jobs.listen(onJob); reload() }
            override fun onStop(owner: LifecycleOwner) { Jobs.unlisten(onJob) }
        })
    }

    private fun reload() {
        io.execute {
            items = runCatching { ApkFiles.list(carContext) }.getOrDefault(emptyList())
            // reconnect in the background (TCP 5555 / saved port / mDNS) so a tap installs right away
            if (!Adb.isConnected(carContext)) AdbLink.ensure(carContext)
            invalidateSafe()
        }
    }

    private fun invalidateSafe() = carContext.mainExecutor.execute { invalidate() }

    override fun onGetTemplate(): Template {
        val job = Jobs.state
        if (job.title.isNotEmpty()) return jobTemplate(job)

        val list = items ?: return ListTemplate.Builder().setTitle("AutoSideload").setLoading(true)
            .setHeaderAction(Action.APP_ICON).build()

        val limit = runCatching {
            carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        }.getOrDefault(6)
        val b = ItemList.Builder()
        val adbOk = Adb.isConnected(carContext)
        b.addItem(Row.Builder()
            .setTitle((if (adbOk) "✓ " else "✗ ") + "ADB")
            .addText(AdbLink.state(carContext) + if (adbOk) "" else L.t(" · bấm để kết nối", " · tap to connect"))
            .setOnClickListener { Jobs.connect(carContext) }
            .build())
        if (list.isEmpty()) {
            b.addItem(Row.Builder().setTitle(L.t("Chưa có file APK", "No APK files"))
                .addText(L.t("Chọn thư mục APK trong app trên điện thoại", "Choose an APK folder in the phone app")).build())
        }
        list.take(limit - 1).forEach { item ->
            b.addItem(Row.Builder()
                .setTitle(item.name)
                .addText(ApkFiles.humanSize(item.size) + (if (item.isSplitArchive) " · split" else "") +
                    if (Config(carContext).playInstaller) L.t(" · nguồn Play", " · Play source") else "")
                .setOnClickListener { Jobs.install(carContext, item) }
                .build())
        }
        return ListTemplate.Builder()
            .setTitle("AutoSideload")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(b.build())
            .setActionStrip(ActionStrip.Builder().addAction(
                Action.Builder().setTitle(L.t("Làm mới", "Refresh")).setOnClickListener { items = null; invalidate(); reload() }.build()
            ).build())
            .build()
    }

    private fun jobTemplate(job: Jobs.State): Template {
        val msg = if (job.busy) job.detail + (if (job.progress >= 0) "  ${(job.progress * 100).toInt()}%" else "")
            else (if (job.ok == true) "✓ " else "✗ ") + job.detail
        val b = MessageTemplate.Builder(msg.ifEmpty { "…" })
            .setTitle(job.title)
            .setHeaderAction(Action.APP_ICON)
        if (job.busy) b.setLoading(true)
        else b.addAction(Action.Builder().setTitle(L.t("Xong", "Done")).setOnClickListener {
            Jobs.clear(); items = null; invalidate(); reload()
        }.build())
        return b.build()
    }
}
