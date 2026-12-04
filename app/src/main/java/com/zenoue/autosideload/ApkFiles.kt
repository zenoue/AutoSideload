package com.zenoue.autosideload

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns

/** An installable file: a plain .apk or a split archive (.apks / .xapk / .apkm = zip of APKs). */
data class ApkItem(val uri: Uri, val name: String, val size: Long, val modified: Long, val fromFolder: Boolean) {
    val ext: String get() = name.substringAfterLast('.', "").lowercase()
    val isSplitArchive: Boolean get() = ext != "apk"
}

/** Lists APK files from the chosen folder (SAF tree) and from individually picked files. */
object ApkFiles {
    val EXTENSIONS = setOf("apk", "apks", "xapk", "apkm")

    fun accepts(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /** Folder files first (newest first), then picked files that are not in the folder. */
    fun list(ctx: Context): List<ApkItem> {
        val cfg = Config(ctx)
        val folder = cfg.folderUri?.let { runCatching { listFolder(ctx, Uri.parse(it)) }.getOrDefault(emptyList()) }.orEmpty()
        val seen = folder.map { it.name to it.size }.toHashSet()
        val picked = cfg.recent.mapNotNull { s ->
            val item = runCatching { query(ctx, Uri.parse(s)) }.getOrNull()
            if (item == null) cfg.removeRecent(s)  // file deleted or permission revoked
            item
        }.filter { (it.name to it.size) !in seen }
        return folder + picked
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
                    if (c.isNull(2)) -1 else c.getLong(2), if (c.isNull(3)) 0 else c.getLong(3), true,
                )
            }
        }
        return out.sortedByDescending { it.modified }
    }

    fun query(ctx: Context, uri: Uri): ApkItem? {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            val name = c.getString(0) ?: uri.lastPathSegment ?: "file.apk"
            return ApkItem(uri, name, if (c.isNull(1)) -1 else c.getLong(1), 0, false)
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
