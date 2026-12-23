package com.ultimate.phonecontrol.core

import com.ultimate.phonecontrol.core.R.string as S
import android.media.MediaScannerConnection
import android.os.Environment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

enum class FileKind(@param:androidx.annotation.StringRes val titleId: Int) { IMAGES(S.images), VIDEO(S.video), AUDIO(S.audio), DOCUMENTS(S.documents), APK(S.apk_files), ARCHIVES(S.archives), OTHER(S.other);
    val title get() = tr(titleId)
}

/** safe = may be preselected. Personal files never are. */
enum class Junk(@param:androidx.annotation.StringRes val titleId: Int, @param:androidx.annotation.StringRes val hintId: Int, val safe: Boolean) {
    TEMP(S.temporary_files, S.aborted_downloads_and_tmp_files_older, true),
    CACHE(S.cache_files, S.files_in_cache_folders_on_shared, true),
    EMPTY(S.empty_folders, S.folders_without_content, true),
    APK(S.apk_files, S.installation_files, false),
    DUPLICATE(S.duplicates, S.exactly_the_same_content_sha_256, false),
    LARGE(S.large_files, S.larger_than_the_chosen_limit, false),
    OLD_DOWNLOAD(S.old_downloads, S.older_than_90_days_in_the, false),
    OLD_MEDIA(S.old_media, S.photos_videos_and_audio_not_modified, false),;
    val title get() = tr(titleId)
    val hint get() = tr(hintId)
}

data class JunkItem(val file: File, val size: Long, val modified: Long, val dir: Boolean = false, val note: String = "")
data class ScanResult(val items: Map<Junk, List<JunkItem>>, val byType: Map<FileKind, Long>, val files: Int, val denied: Int) {
    val safeItems get() = items.filterKeys { it.safe }.values.flatten().distinctBy { it.file }
    val safeBytes get() = safeItems.sumOf { it.size }
}
data class DeleteResult(val deleted: Int, val bytes: Long, val failed: List<File>, val gone: List<JunkItem> = emptyList()) {
    /** Keeps an exact list of what was deleted, so the user can look it up later. */
    suspend fun save(source: String) {
        if (deleted == 0 && failed.isEmpty()) return
        val o = JSONObject().put("items", JSONArray(gone.take(MAX).map { JSONObject().put("p", it.file.path).put("s", it.size).put("d", it.dir) }))
            .put("failed", JSONArray(failed.take(MAX).map { it.path }))
        Core.db.dao().add(CleanRow(time = System.currentTimeMillis(), source = source, deleted = deleted, bytes = bytes, failed = failed.size, json = o.toString()))
    }
    companion object {
        const val MAX = 1000
        fun items(json: String): List<Triple<String, Long, Boolean>> = JSONObject(json).getJSONArray("items").let { a ->
            List(a.length()) { a.getJSONObject(it) }.map { Triple(it.getString("p"), it.getLong("s"), it.getBoolean("d")) } }
        fun failed(json: String): List<String> = JSONObject(json).getJSONArray("failed").let { a -> List(a.length()) { a.getString(it) } }
    }
}

class Cleaner(private val root: File = Environment.getExternalStorageDirectory(), private val now: Long = System.currentTimeMillis()) {
    private val day = 86_400_000L
    private val cacheDirs = setOf("cache", ".cache", "caches", ".thumbnails", ".tmp", ".temp")
    private val tempExt = setOf("tmp", "temp", "crdownload", "part", "partial")
    private val video = setOf("mp4", "mkv", "webm", "mov", "avi", "3gp")
    private val image = setOf("jpg", "jpeg", "png", "webp", "heic", "gif", "dng")
    private val audio = setOf("mp3", "m4a", "ogg", "opus", "flac", "wav", "aac")
    private val docs = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub", "csv")

    suspend fun scan(largeMb: Int, onProgress: (Int) -> Unit = {}): ScanResult = withContext(Dispatchers.IO) {
        val found = Junk.entries.associateWith { mutableListOf<JunkItem>() }
        val types = linkedMapOf<FileKind, Long>()
        val bySize = HashMap<Long, MutableList<JunkItem>>()
        var count = 0
        var denied = 0
        val ctx = currentCoroutineContext()

        /** Returns true if the folder (recursively) contains no files. */
        fun walk(d: File, depth: Int, inCache: Boolean): Boolean {
            ctx.ensureActive()
            val kids = d.listFiles() ?: run { denied++; return false }
            var empty = true
            for (f in kids) {
                if (Files.isSymbolicLink(f.toPath())) { empty = false; continue }
                if (f.isDirectory) {
                    // Private app folders and system folders are left alone.
                    if (depth == 0 && f.name == "Android") { empty = false; continue }
                    val e = walk(f, depth + 1, inCache || f.name.lowercase() in cacheDirs)
                    if (e && depth > 0) found[Junk.EMPTY]!! += JunkItem(f, 0, f.lastModified(), dir = true)
                    if (!e || depth == 0) empty = false
                    continue
                }
                empty = false
                if (++count % 250 == 0) onProgress(count)
                val ext = f.extension.lowercase()
                val item = JunkItem(f, f.length(), f.lastModified())
                val type = when (ext) {
                    in image -> FileKind.IMAGES; in video -> FileKind.VIDEO; in audio -> FileKind.AUDIO; in docs -> FileKind.DOCUMENTS
                    "apk", "xapk", "apks", "apkm" -> FileKind.APK; "zip", "rar", "7z", "gz", "tar" -> FileKind.ARCHIVES; else -> FileKind.OTHER
                }
                types.merge(type, item.size, Long::plus)
                val age = now - item.modified
                when {
                    f.name == ".nomedia" -> continue
                    inCache -> { found[Junk.CACHE]!! += item; continue }
                    ext in tempExt && age > 7 * day -> { found[Junk.TEMP]!! += item; continue }
                    type == FileKind.APK -> found[Junk.APK]!! += item
                }
                if (item.size > largeMb * 1024L * 1024) found[Junk.LARGE]!! += item
                if (age > 90 * day && f.path.startsWith(File(root, "Download").path + "/")) found[Junk.OLD_DOWNLOAD]!! += item
                if (age > 365 * day && type in setOf(FileKind.IMAGES, FileKind.VIDEO, FileKind.AUDIO)) found[Junk.OLD_MEDIA]!! += item
                if (item.size >= 64 * 1024) bySize.getOrPut(item.size) { mutableListOf() } += item
            }
            return empty
        }
        walk(root, 0, false)

        for (group in bySize.values.filter { it.size > 1 }) {
            ctx.ensureActive()
            // Cheap check on the first 64 KB first, the full content only after that.
            group.groupBy { hash(it.file, 64 * 1024) }.filter { it.key != null && it.value.size > 1 }.values.forEach { maybe ->
                maybe.groupBy { hash(it.file, Long.MAX_VALUE) }.filter { it.key != null && it.value.size > 1 }.values.forEach { same ->
                    val keep = same.minBy { it.modified }
                    found[Junk.DUPLICATE]!! += same.filter { it !== keep }.map { it.copy(note = tr(S.same_as, keep.file.path)) }
                }
            }
        }
        ScanResult(found.mapValues { (k, v) -> if (k == Junk.EMPTY) v else v.sortedByDescending { it.size } }.filterValues { it.isNotEmpty() },
            types.toList().sortedByDescending { it.second }.toMap(), count, denied)
    }

    private fun hash(f: File, limit: Long): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            var left = limit
            while (left > 0) {
                val n = s.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                md.update(buf, 0, n)
                left -= n
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    /** Deletes only what has not changed since the scan and lies within the scanned storage. */
    suspend fun delete(items: Collection<JunkItem>): DeleteResult = withContext(Dispatchers.IO) {
        val rootPath = root.canonicalPath + "/"
        var n = 0
        var bytes = 0L
        val failed = mutableListOf<File>()
        val gone = mutableListOf<JunkItem>()
        // Deepest folders first, so nested empty folders disappear together.
        for (it in items.distinctBy { it.file }.sortedWith(compareBy<JunkItem> { it.dir }.thenByDescending { it.file.path.length })) {
            currentCoroutineContext().ensureActive()
            val f = it.file
            val ok = runCatching {
                f.canonicalPath.startsWith(rootPath) && !Files.isSymbolicLink(f.toPath()) &&
                    (if (it.dir) f.isDirectory && f.list()?.isEmpty() == true
                    else f.isFile && f.length() == it.size && f.lastModified() == it.modified) && f.delete()
            }.getOrDefault(false)
            if (ok) { n++; bytes += it.size; gone += it } else failed += f
        }
        if (gone.isNotEmpty()) runCatching { MediaScannerConnection.scanFile(Core.app, gone.map { it.file.path }.toTypedArray(), null, null) }
        DeleteResult(n, bytes, failed, gone)
    }
}
