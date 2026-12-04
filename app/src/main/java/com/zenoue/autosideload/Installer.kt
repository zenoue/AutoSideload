package com.zenoue.autosideload

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AdbStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Installs packages through the in-app ADB shell (uid shell = same rights as `adb install` from a PC).
 * With [Config.playInstaller] the installer package is set to Google Play (`-i com.android.vending`):
 * Android Auto only runs Car App Library apps that it believes came from a trusted store.
 */
object Installer {
    data class Outcome(val ok: Boolean, val message: String)

    /** Progress: bytes sent so far / total (total may be -1). */
    fun interface Progress { fun update(done: Long, total: Long) }

    private const val TIMEOUT_MS = 10 * 60_000L

    private fun flags(play: Boolean) = "-r -t" + if (play) " -i ${Config.PLAY_STORE}" else ""

    fun install(ctx: Context, item: ApkItem, play: Boolean, progress: Progress): Outcome {
        if (!AdbLink.ensure(ctx)) return Outcome(false, L.t("ADB chưa kết nối: ", "ADB not connected: ") + (Adb.lastError ?: ""))
        return try {
            if (item.isSplitArchive) installArchive(ctx, item, play, progress) else installApk(ctx, item, play, progress)
        } catch (t: Throwable) {
            Adb.onCommandError(ctx, t)
            Outcome(false, t.message ?: t.toString())
        } finally {
            File(ctx.cacheDir, "install").deleteRecursively()
        }
    }

    /** Single APK: streamed straight from the content URI into `cmd package install -S <size>`. */
    private fun installApk(ctx: Context, item: ApkItem, play: Boolean, progress: Progress): Outcome {
        var size = item.file?.length() ?: item.size
        var local: File? = item.file
        if (size <= 0) {
            size = runCatching { ctx.contentResolver.openAssetFileDescriptor(item.uri, "r")?.use { it.length } }.getOrNull() ?: -1
        }
        if (size <= 0) { local = copyToCache(ctx, item); size = local.length() }
        val input = local?.inputStream() ?: ctx.contentResolver.openInputStream(item.uri)
            ?: return Outcome(false, L.t("Không đọc được file", "Cannot read the file"))
        val out = input.use { streamTo(ctx, "exec:cmd package install ${flags(play)} -S $size", it, 0, size, size, progress) }
        return result(out)
    }

    /** Split archive: copy to cache, then install-create / install-write per split / install-commit. */
    private fun installArchive(ctx: Context, item: ApkItem, play: Boolean, progress: Progress): Outcome {
        val file = item.file ?: copyToCache(ctx, item)
        ZipFile(file).use { zip ->
            val all = zip.entries().toList().filter { !it.isDirectory && it.name.endsWith(".apk", true) && it.size > 0 }
            if (all.isEmpty()) return Outcome(false, L.t("Không có APK nào trong file (file .apkm mã hoá không hỗ trợ)", "No APK inside the archive (encrypted .apkm is not supported)"))
            val entries = filterAbis(all.map { it.name }).let { keep -> all.filter { it.name in keep } }
            val total = entries.sumOf { it.size }
            val created = Adb.run(ctx, "cmd package install-create ${flags(play)} -S $total", 60_000)
            val session = Regex("\\[(\\d+)]").find(created.output)?.groupValues?.get(1)
                ?: return Outcome(false, created.output.trim().ifEmpty { "install-create failed" })
            var done = 0L
            for ((i, e) in entries.withIndex()) {
                val name = "${i}_" + e.name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
                val out = zip.getInputStream(e).use {
                    streamTo(ctx, "exec:cmd package install-write -S ${e.size} $session $name -", it, done, e.size, total, progress)
                }
                if (!out.contains("Success")) {
                    Adb.run(ctx, "cmd package install-abandon $session", 30_000)
                    return Outcome(false, "${e.name}: ${out.trim()}")
                }
                done += e.size
            }
            return result(Adb.run(ctx, "cmd package install-commit $session", TIMEOUT_MS).output)
        }
    }

    /** Drops native-library splits for ABIs this device cannot run (keeps everything if nothing matches). */
    fun filterAbis(names: List<String>): Set<String> {
        val known = setOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64", "mips", "mips64")
        val supported = Build.SUPPORTED_ABIS.map { it.replace('-', '_') }.toSet()
        fun abiOf(n: String) = n.substringAfterLast('/').removeSuffix(".apk").split('.').lastOrNull { it in known }
        val keep = names.filter { n -> abiOf(n)?.let { it in supported } ?: true }
        val hasNative = names.any { abiOf(it) != null }
        val keptNative = keep.any { abiOf(it) != null }
        return (if (hasNative && !keptNative) names else keep).toSet()
    }

    /**
     * Reinstalls an app that is already on the phone from its own APK files (`pm path`), changing nothing
     * but the installer. Used to make sideloaded apps (ASL included) visible in Android Auto.
     */
    fun reinstallAsPlay(ctx: Context, pkg: String): Outcome {
        if (!AdbLink.ensure(ctx)) return Outcome(false, L.t("ADB chưa kết nối: ", "ADB not connected: ") + (Adb.lastError ?: ""))
        if (!pkg.matches(Regex("[A-Za-z0-9._]+"))) return Outcome(false, "bad package name")
        val script = """
            P=${'$'}(pm path $pkg | sed 's/^package://')
            [ -n "${'$'}P" ] || { echo "Failure [not installed]"; exit 1; }
            S=${'$'}(pm install-create ${flags(true)} | sed -n 's/.*\[\([0-9]*\)\].*/\1/p')
            [ -n "${'$'}S" ] || { echo "Failure [install-create]"; exit 1; }
            i=0
            for f in ${'$'}P; do
              i=${'$'}((i+1))
              pm install-write -S ${'$'}(stat -c %s "${'$'}f") ${'$'}S "${'$'}i-${'$'}(basename "${'$'}f")" "${'$'}f" >/dev/null || { pm install-abandon ${'$'}S; echo "Failure [install-write ${'$'}f]"; exit 1; }
            done
            pm install-commit ${'$'}S
        """.trimIndent()
        return try { result(Adb.run(ctx, script, TIMEOUT_MS).output) } catch (t: Throwable) {
            Adb.onCommandError(ctx, t); Outcome(false, t.message ?: t.toString())
        }
    }

    private fun result(out: String): Outcome {
        val text = out.trim()
        val ok = text.lines().any { it.trim().startsWith("Success") }
        return Outcome(ok, if (ok) L.t("Cài xong", "Installed") else text.ifEmpty { L.t("Không có phản hồi từ pm", "No answer from pm") })
    }

    private fun copyToCache(ctx: Context, item: ApkItem): File {
        val dir = File(ctx.cacheDir, "install").apply { mkdirs() }
        val f = File(dir, "pkg." + item.ext)
        (ctx.contentResolver.openInputStream(item.uri) ?: throw java.io.IOException("cannot open ${item.name}")).use { i ->
            f.outputStream().use { i.copyTo(it, 256 * 1024) }
        }
        return f
    }

    /** Opens an adbd service, writes exactly [len] bytes of [input] to it, then reads its answer. */
    private fun streamTo(ctx: Context, service: String, input: InputStream, base: Long, len: Long, total: Long, progress: Progress): String {
        val st: AdbStream = Adb.open(ctx, service)
        try {
            // AdbStream.write() waits for adbd's OKAY only once per call and then sends every maxData-sized
            // packet back to back - keep each call within one packet so the ADB flow control holds.
            val chunk = runCatching { AdbManager.get(ctx).adbConnection?.maxData }.getOrNull()?.takeIf { it > 0 } ?: 4096
            val buf = ByteArray(minOf(chunk, 256 * 1024))
            var sent = 0L
            var lastReport = 0L
            while (sent < len) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), len - sent).toInt())
                if (n < 0) throw java.io.IOException("file ended early ($sent of $len bytes)")
                st.write(buf, 0, n)
                sent += n
                val now = System.currentTimeMillis()
                if (now - lastReport > 250 || sent == len) { progress.update(base + sent, total); lastReport = now }
            }
            st.flush()
            return Adb.readAll(st, TIMEOUT_MS)
        } finally {
            try { st.close() } catch (_: Throwable) { }
        }
    }
}
