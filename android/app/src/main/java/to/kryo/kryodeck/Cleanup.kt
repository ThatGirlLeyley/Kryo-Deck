package to.kryo.kryodeck

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject

data class CleanupItem(
    val uri: Uri,
    val name: String,
    val relPath: String,
    val size: Long,
    val kind: String, // "File", "Folder" or "Empty folder"
    val urisToDelete: List<Uri>, // deepest first; the item's own folder is last
)

data class CleanupEntry(val time: Long, val folder: String, val freed: Long, val deleted: Int, val failed: Int)

/** Scans and deletes junk inside one folder the user picked with Android's folder picker (SAF). */
object Cleanup {
    private val junkFolders = setOf(
        "cache", ".cache", "temp", "tmp", "logs", "crashpad",
        "__pycache__", ".thumbnails", "shader_cache", "code_cache",
    )
    private val junkExts = listOf(".log", ".tmp", ".temp", ".bak", ".dmp", ".cache", ".etm", ".stackdump")

    private data class Row(val docId: String, val name: String, val isDir: Boolean, val size: Long)

    /** Children of one folder, or null if the folder could not be read (so it is never called empty by mistake). */
    private fun children(ctx: Context, tree: Uri, parentDocId: String): List<Row>? {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val out = mutableListOf<Row>()
        try {
            val cursor = ctx.contentResolver.query(uri, cols, null, null, null) ?: return null
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2)
                    val size = if (c.isNull(3)) 0L else c.getLong(3)
                    out += Row(id, name, mime == DocumentsContract.Document.MIME_TYPE_DIR, size)
                }
            }
        } catch (e: Exception) {
            return null
        }
        return out
    }

    private fun isJunkFile(name: String): Boolean {
        val n = name.lowercase()
        return junkExts.any { n.endsWith(it) }
    }

    fun scan(ctx: Context, tree: Uri): List<CleanupItem> {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val items = mutableListOf<CleanupItem>()
        walk(ctx, tree, rootId, "", items)
        return items.sortedByDescending { it.size }
    }

    private fun walk(ctx: Context, tree: Uri, docId: String, rel: String, items: MutableList<CleanupItem>) {
        val kids = children(ctx, tree, docId) ?: return
        if (kids.isEmpty()) {
            if (rel.isNotEmpty()) {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                items += CleanupItem(uri, rel.substringAfterLast('/'), rel, 0L, "Empty folder", listOf(uri))
            }
            return
        }
        for (k in kids) {
            val path = if (rel.isEmpty()) k.name else "$rel/${k.name}"
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, k.docId)
            if (k.isDir) {
                if (k.name.lowercase() in junkFolders) {
                    val uris = mutableListOf<Uri>()
                    val size = collectTree(ctx, tree, k.docId, uris)
                    uris += uri
                    items += CleanupItem(uri, k.name, path, size, "Folder", uris)
                } else {
                    walk(ctx, tree, k.docId, path, items)
                }
            } else if (isJunkFile(k.name)) {
                items += CleanupItem(uri, k.name, path, k.size, "File", listOf(uri))
            }
        }
    }

    /** Adds every file and folder under docId to out, children before their parent. Returns the total size. */
    private fun collectTree(ctx: Context, tree: Uri, docId: String, out: MutableList<Uri>): Long {
        var total = 0L
        val kids = children(ctx, tree, docId) ?: return total
        for (k in kids) {
            val u = DocumentsContract.buildDocumentUriUsingTree(tree, k.docId)
            if (k.isDir) total += collectTree(ctx, tree, k.docId, out) else total += k.size
            out += u
        }
        return total
    }

    /** Deletes one item. freed counts the item's size only when every part was deleted. */
    fun delete(ctx: Context, item: CleanupItem): Triple<Int, Int, Long> {
        var ok = 0
        var failed = 0
        for (u in item.urisToDelete) {
            try {
                if (DocumentsContract.deleteDocument(ctx.contentResolver, u)) ok++ else failed++
            } catch (e: Exception) {
                failed++
            }
        }
        return Triple(ok, failed, if (failed == 0) item.size else 0L)
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences("kryodeck", Context.MODE_PRIVATE)

    fun history(ctx: Context): List<CleanupEntry> {
        val raw = sp(ctx).getString("cleanup_history", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CleanupEntry(
                    o.optLong("time"), o.optString("folder"), o.optLong("freed"),
                    o.optInt("deleted"), o.optInt("failed"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addHistory(ctx: Context, entry: CleanupEntry) {
        val list = (listOf(entry) + history(ctx)).take(8)
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject()
                    .put("time", e.time).put("folder", e.folder).put("freed", e.freed)
                    .put("deleted", e.deleted).put("failed", e.failed),
            )
        }
        sp(ctx).edit().putString("cleanup_history", arr.toString()).apply()
    }
}
