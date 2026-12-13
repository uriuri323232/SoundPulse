package com.soundpulse

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable data class Mark(val uri: String, val ms: Long, val text: String, val flag: Boolean = false)
@Serializable data class Last(val uri: String, val name: String, val size: Long = 0L, val mod: Long = 0L)
@Serializable data class AppData(
    val folder: String? = null, val played: Set<String> = emptySet(), val marks: List<Mark> = emptyList(), val fx: Boolean = true,
    val pos: Map<String, Long> = emptyMap(), val speed: Float = 1f, val skip: Boolean = false,
    val autoNext: Boolean = true, val invert: Boolean = false, val speak: Boolean = false,
    val skin: String = "soundpulse", val palette: String = "aurora", val hyper: Boolean = false, val repeat: Boolean = false,
    val last: Last? = null, val dur: Map<String, Long> = emptyMap(), val skipSec: Int = 30, val sort: String = "name",
    val smartRewind: Boolean = true
)

val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

class Store(ctx: Context) {
    private val f = File(ctx.filesDir, "soundpulse.json")
    fun load(): AppData = runCatching { json.decodeFromString(AppData.serializer(), f.readText()) }
        .recoverCatching { json.decodeFromString(AppData.serializer(), File(f.path + ".tmp").readText()) }.getOrDefault(AppData())
    @Synchronized fun save(d: AppData) = runCatching {
        val tmp = File(f.path + ".tmp")
        tmp.writeText(json.encodeToString(AppData.serializer(), d))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }
}

class Clip(val name: String, val uri: Uri, val size: Long, val mod: Long, val audio: Boolean)

class Folder(val doc: DocumentFile, val name: String)

/** Lists the files of the chosen folder (works for internal storage and SD card via the system picker). */
fun clips(ctx: Context, tree: Uri): List<Clip> = runCatching {
    DocumentFile.fromTreeUri(ctx, tree)?.listFiles()?.filter { it.isFile }?.map {
        Clip(it.name ?: "?", it.uri, it.length(), it.lastModified(), (it.type ?: "").startsWith("audio/"))
    }?.sortedBy { it.name.lowercase() } ?: emptyList()
}.getOrDefault(emptyList())

fun rootDoc(ctx: Context, tree: Uri): DocumentFile? = runCatching { DocumentFile.fromTreeUri(ctx, tree) }.getOrNull()

/** Subfolders and files of one folder, for file-explorer style browsing. */
fun browse(ctx: Context, dir: DocumentFile): Pair<List<Folder>, List<Clip>> =
    fastBrowse(ctx, dir) ?: slowBrowse(ctx, dir)

/** One ContentResolver query for the whole folder instead of several binder calls per file (much faster on big folders). */
private fun fastBrowse(ctx: Context, dir: DocumentFile): Pair<List<Folder>, List<Clip>>? = runCatching {
    val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(dir.uri, android.provider.DocumentsContract.getDocumentId(dir.uri))
    val cols = arrayOf(
        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID, android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE, android.provider.DocumentsContract.Document.COLUMN_SIZE,
        android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED)
    val folders = ArrayList<Folder>(); val files = ArrayList<Clip>()
    ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
        while (c.moveToNext()) {
            val id = c.getString(0) ?: continue
            val name = c.getString(1) ?: "?"; val mime = c.getString(2) ?: ""
            val u = android.provider.DocumentsContract.buildDocumentUriUsingTree(dir.uri, id)
            if (mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) {
                DocumentFile.fromTreeUri(ctx, u)?.let { folders.add(Folder(it, name)) }
            } else files.add(Clip(name, u, if (c.isNull(3)) 0L else c.getLong(3), if (c.isNull(4)) 0L else c.getLong(4), mime.startsWith("audio/")))
        }
    } ?: return@runCatching null
    folders.sortBy { it.name.lowercase() }; files.sortBy { it.name.lowercase() }
    folders to files
}.getOrNull()

private fun slowBrowse(ctx: Context, dir: DocumentFile): Pair<List<Folder>, List<Clip>> = runCatching {
    val items = dir.listFiles()
    val folders = items.filter { it.isDirectory }
        .map { Folder(it, it.name ?: "?") }.sortedBy { it.name.lowercase() }
    val files = items.filter { it.isFile }
        .map { Clip(it.name ?: "?", it.uri, it.length(), it.lastModified(), (it.type ?: "").startsWith("audio/")) }
        .sortedBy { it.name.lowercase() }
    folders to files
}.getOrDefault(emptyList<Folder>() to emptyList())
