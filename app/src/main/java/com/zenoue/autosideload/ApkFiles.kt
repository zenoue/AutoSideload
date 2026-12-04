package com.zenoue.autosideload

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File

/** An installable file: a plain .apk or a split archive (.apks / .xapk / .apkm = zip of APKs). */
data class ApkItem(val uri: Uri, val name: String, val size: Long, val modified: Long, val file: File? = null) {
    /** A copy inside ASL (picked / shared files): deleted once it is installed. */
    val isCopy: Boolean get() = file != null

    val ext: String get() = name.substringAfterLast('.', "").lowercase()
    val isSplitArchive: Boolean get() = ext != "apk"
}

/**
 * Lists APK files: copies inside ASL (picked / shared files, newest first), then the chosen folder (SAF tree).
 * Picked files are copied into ASL so they stay installable from the car even if the original moves.
 */
object ApkFiles {
    val EXTENSIONS = setOf("apk", "apks", "xapk", "apkm")

    fun accepts(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    fun copiesDir(ctx: Context) = File(ctx.filesDir, "apks").apply { mkdirs() }

    fun copies(ctx: Context): List<ApkItem> =
        (copiesDir(ctx).listFiles() ?: emptyArray())
            .filter { it.isFile && accepts(it.name) && !it.name.startsWith(".") }
            .sortedByDescending { it.lastModified() }
            .map { ApkItem(Uri.fromFile(it), it.name, it.length(), it.lastModified(), it) }

    fun list(ctx: Context): List<ApkItem> {
        val folder = Config(ctx).folderUri?.let { runCatching { listFolder(ctx, Uri.parse(it)) }.getOrDefault(emptyList()) }.orEmpty()
        return copies(ctx) + folder
    }

    /**
     * Copies a picked / shared file into ASL. Written to a hidden temp name first so a half-copied file is
     * never listed. Returns null when the file cannot be read or is not an APK/APKS/XAPK/APKM.
     */
    fun import(ctx: Context, uri: Uri, progress: (Long, Long) -> Unit): ApkItem? {
        val src = query(ctx, uri) ?: return null
        if (!accepts(src.name)) return null
        val dir = copiesDir(ctx)
        val clean = src.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")
        var dest = File(dir, clean)
        var n = 1
        while (dest.exists()) dest = File(dir, clean.substringBeforeLast('.') + " ($n)." + src.ext).also { n++ }
        val tmp = File(dir, ".importing")
        try {
            (ctx.contentResolver.openInputStream(uri) ?: return null).use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        val r = input.read(buf); if (r < 0) break
                        out.write(buf, 0, r); done += r
                        val now = System.currentTimeMillis()
                        if (now - last > 250) { progress(done, src.size); last = now }
                    }
                }
            }
            if (!tmp.renameTo(dest)) return null
        } finally { tmp.delete() }
        return ApkItem(Uri.fromFile(dest), dest.name, dest.length(), dest.lastModified(), dest)
    }

    private fun listFolder(ctx: Context, tree: Uri): List<ApkItem> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = ArrayList<ApkItem>()
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (!accepts(name)) continue
                out += ApkItem(
                    DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name,
                    if (c.isNull(2)) -1 else c.getLong(2), if (c.isNull(3)) 0 else c.getLong(3),
                )
            }
        }
        return out.sortedByDescending { it.modified }
    }

    fun query(ctx: Context, uri: Uri): ApkItem? {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            val name = c.getString(0) ?: uri.lastPathSegment ?: "file.apk"
            return ApkItem(uri, name, if (c.isNull(1)) -1 else c.getLong(1), 0)
        }
        return null
    }

    /** Keeps read access to a picked file / folder across reboots. */
    fun persist(ctx: Context, uri: Uri) {
        try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) { }
    }

    fun humanSize(b: Long): String = when {
        b < 0 -> "?"
        b < 1024 * 1024 -> "%.0f KB".format(b / 1024.0)
        b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / 1048576.0)
        else -> "%.2f GB".format(b / 1073741824.0)
    }
}
