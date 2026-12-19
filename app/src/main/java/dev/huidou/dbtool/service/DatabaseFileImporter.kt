package dev.huidou.dbtool.service

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import dev.huidou.db.util.BundledSqlite
import dev.huidou.db.util.DatabaseFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** 一个待导入的 SQLite 附属文件（-journal / -wal / -shm） */
data class ImportSidecar(val suffix: String, val uri: Uri)

/** 一个待导入的数据库文件及其附属文件 */
data class ImportCandidate(
    val uri: Uri,
    val sourceName: String,
    val targetName: String,
    val sidecars: List<ImportSidecar>
)

/** 文件选择后的预分析结果 */
data class FileImportAnalysis(
    val candidates: List<ImportCandidate>,
    /** 目标目录中已存在同名数据库的主库名 */
    val conflicts: List<String>,
    /** 不是有效 SQLite 数据库的文件名 */
    val invalidNames: List<String>,
    /** 找不到对应主数据库的附属文件名 */
    val orphanSidecars: List<String>
)

/** 实际导入结果 */
data class FileImportResult(
    val importedDatabases: Int,
    val importedSidecars: Int,
    val skipped: Int,
    val failed: Int
)

/**
 * 手工导入 SQLite 数据库文件。
 *
 * - 支持 .sqlite / .db / .sqlite3 / .db3；其他后缀的文件需通过 SQLite 文件头校验，导入时补 .sqlite
 * - 选中的附属文件（123.db-journal / -wal / -shm）按主库名归组；只选主库时也会尝试探测
 *   同目录的附属文件（受文件提供器授权范围限制，读不到时忽略）
 * - 导入时先在临时目录落盘并打开验证（触发 SQLite 热日志 / WAL 恢复），成功后再替换目标
 */
object DatabaseFileImporter {

    private const val TAG = "DatabaseFileImporter"
    private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** 分析文件选择器返回的 URI，完成校验、附属文件归组与同名冲突检测 */
    fun analyze(resolver: ContentResolver, uris: List<Uri>, databaseDir: File?): FileImportAnalysis {
        val invalidNames = mutableListOf<String>()
        val sidecarUris = mutableMapOf<String, MutableMap<String, Uri>>() // 主库名 -> (后缀 -> uri)
        val mainEntries = mutableListOf<Pair<Uri, String>>() // uri to 显示名

        uris.forEach { uri ->
            val displayName = resolveDisplayName(resolver, uri)
            val name = displayName?.let(::sanitizeFileName)
            if (name == null) {
                invalidNames.add(displayName ?: uri.toString())
                return@forEach
            }
            val suffix = DatabaseFiles.sidecarSuffix(name)
            if (suffix != null) {
                val base = name.dropLast(suffix.length)
                if (base.isBlank()) {
                    invalidNames.add(name)
                } else {
                    sidecarUris.getOrPut(base) { mutableMapOf() }[suffix] = uri
                }
            } else {
                mainEntries.add(uri to name)
            }
        }

        // 只选中了附属文件时，尝试从同一目录找回主数据库
        val knownMains = mainEntries.map { it.second }.toMutableSet()
        sidecarUris.keys.toList().forEach { base ->
            if (base in knownMains) return@forEach
            val anySidecar = sidecarUris[base]?.values?.firstOrNull() ?: return@forEach
            val mainUri = probeSibling(resolver, anySidecar, base)?.takeIf { hasSqliteHeader(resolver, it) }
            if (mainUri != null) {
                mainEntries.add(mainUri to base)
                knownMains.add(base)
            }
        }

        val candidates = mutableListOf<ImportCandidate>()
        mainEntries.forEach { (uri, name) ->
            if (!hasSqliteHeader(resolver, uri)) {
                invalidNames.add(name)
                return@forEach
            }
            val targetName = normalizeTargetName(name)
            val selectedSidecars = sidecarUris.remove(name)
            val sidecars = mutableListOf<ImportSidecar>()
            DatabaseFiles.SIDECAR_SUFFIXES.forEach { suffix ->
                val sidecarUri = selectedSidecars?.get(suffix)
                    ?: probeSibling(resolver, uri, name + suffix)
                if (sidecarUri != null) {
                    sidecars.add(ImportSidecar(suffix, sidecarUri))
                }
            }
            candidates.add(ImportCandidate(uri, name, targetName, sidecars))
        }

        // 剩余未匹配到有效主库的附属文件
        val orphanSidecars = mutableListOf<String>()
        sidecarUris.forEach { (base, suffixes) ->
            suffixes.keys.forEach { suffix -> orphanSidecars.add(base + suffix) }
        }

        val conflicts = if (databaseDir == null) {
            emptyList()
        } else {
            candidates.map { it.targetName }.filter { File(databaseDir, it).exists() }
        }
        return FileImportAnalysis(candidates, conflicts, invalidNames, orphanSidecars)
    }

    /** 将分析通过的候选数据库导入应用 databases 目录（在 IO 调度器执行） */
    suspend fun import(
        context: Context,
        candidates: List<ImportCandidate>,
        overwrite: Boolean
    ): FileImportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val databaseDir = DatabaseFiles.databaseDirectory(context)
        if (databaseDir == null) {
            Log.e(TAG, "Database directory unavailable")
            return@withContext FileImportResult(0, 0, 0, candidates.size)
        }
        databaseDir.mkdirs()

        var importedDatabases = 0
        var importedSidecars = 0
        var skipped = 0
        var failed = 0
        candidates.forEach { candidate ->
            val target = File(databaseDir, candidate.targetName)
            if (target.exists() && !overwrite) {
                skipped++
                return@forEach
            }
            if (importCandidate(resolver, candidate, databaseDir, target)) {
                importedDatabases++
                importedSidecars += candidate.sidecars.size
            } else {
                failed++
            }
        }
        FileImportResult(importedDatabases, importedSidecars, skipped, failed)
    }

    private fun importCandidate(
        resolver: ContentResolver,
        candidate: ImportCandidate,
        databaseDir: File,
        target: File
    ): Boolean {
        // 先在独立临时目录中落盘并验证，失败不影响已有数据库
        val workDir = File(databaseDir, ".import_${candidate.targetName}_${System.nanoTime()}")
        if (!workDir.mkdirs()) {
            Log.w(TAG, "Failed to create temp dir for ${candidate.targetName}")
            return false
        }
        try {
            val stagedMain = File(workDir, candidate.targetName)
            copyUri(resolver, candidate.uri, stagedMain)
            candidate.sidecars.forEach { sidecar ->
                copyUri(resolver, sidecar.uri, File(workDir, candidate.targetName + sidecar.suffix))
            }
            // 打开一次：确认是可读的 SQLite 文件，同时让 SQLite 恢复热日志 / WAL
            validateDatabase(stagedMain)

            // 替换目标主文件与附属文件（先清理旧的残留附属文件，避免新旧混用）
            DatabaseFiles.SIDECAR_SUFFIXES.forEach { suffix ->
                File(databaseDir, candidate.targetName + suffix).delete()
            }
            if (target.exists()) target.delete()
            if (!stagedMain.renameTo(target)) {
                throw IOException("Failed to move staged database to ${target.name}")
            }
            DatabaseFiles.SIDECAR_SUFFIXES.forEach { suffix ->
                val stagedSidecar = File(workDir, candidate.targetName + suffix)
                if (!stagedSidecar.exists()) return@forEach
                val dest = File(databaseDir, candidate.targetName + suffix)
                dest.delete()
                if (!stagedSidecar.renameTo(dest)) {
                    throw IOException("Failed to move staged sidecar to ${dest.name}")
                }
            }
            Log.d(TAG, "Imported ${candidate.targetName} (sidecars=${candidate.sidecars.size})")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to import ${candidate.sourceName}", e)
            target.delete()
            DatabaseFiles.SIDECAR_SUFFIXES.forEach { suffix ->
                File(databaseDir, candidate.targetName + suffix).delete()
            }
            return false
        } finally {
            workDir.deleteRecursively()
        }
    }

    /** 打开数据库并读取 schema，确保导入的文件是可用的 SQLite 数据库 */
    private fun validateDatabase(file: File) {
        BundledSqlite.use(file.absolutePath) { connection ->
            connection.prepare("SELECT COUNT(*) FROM sqlite_master").use { statement ->
                statement.step()
            }
        }
    }

    private fun copyUri(resolver: ContentResolver, uri: Uri, dest: File) {
        val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open input stream: $uri")
        input.use { source ->
            dest.outputStream().use { output -> source.copyTo(output) }
        }
    }

    private fun hasSqliteHeader(resolver: ContentResolver, uri: Uri): Boolean {
        return try {
            resolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(SQLITE_HEADER.size)
                var read = 0
                while (read < header.size) {
                    val count = input.read(header, read, header.size - read)
                    if (count <= 0) break
                    read += count
                }
                read == SQLITE_HEADER.size && header.contentEquals(SQLITE_HEADER)
            } ?: false
        } catch (e: Exception) {
            Log.w(TAG, "Cannot read header: $uri", e)
            false
        }
    }

    private fun resolveDisplayName(resolver: ContentResolver, uri: Uri): String? {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        val name = cursor.getString(index)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Cannot query display name: $uri", e)
        }
        val segment = uri.lastPathSegment ?: return null
        return Uri.decode(segment.substringAfterLast('/'))
    }

    private fun sanitizeFileName(raw: String): String? {
        val name = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        if (name.isEmpty() || name == "." || name == "..") return null
        val cleaned = name.filter { it >= ' ' }
        return cleaned.ifEmpty { null }
    }

    /** 展示后缀不是数据库后缀时补 .sqlite，确保导入后能在列表显示 */
    private fun normalizeTargetName(sourceName: String): String {
        return if (DatabaseFiles.isDatabaseFileName(sourceName)) sourceName else "$sourceName.sqlite"
    }

    /**
     * 尝试访问与 [uri] 同目录的文件 [siblingName]。
     * 受 SAF 授权粒度限制，部分文件提供器会拒绝读取未选中的文件，此时返回 null。
     */
    private fun probeSibling(resolver: ContentResolver, uri: Uri, siblingName: String): Uri? {
        val candidate = siblingUri(uri, siblingName) ?: return null
        return try {
            val stream = resolver.openInputStream(candidate) ?: return null
            stream.close()
            candidate
        } catch (e: Exception) {
            null
        }
    }

    private fun siblingUri(uri: Uri, siblingName: String): Uri? {
        return try {
            val authority = uri.authority ?: return null
            val documentId = DocumentsContract.getDocumentId(uri)
            val separator = documentId.lastIndexOfAny(charArrayOf('/', ':'))
            if (separator < 0) return null
            val newDocumentId = documentId.substring(0, separator + 1) + siblingName
            if (DocumentsContract.isTreeUri(uri)) {
                DocumentsContract.buildDocumentUriUsingTree(uri, newDocumentId)
            } else {
                DocumentsContract.buildDocumentUri(authority, newDocumentId)
            }
        } catch (e: Exception) {
            null
        }
    }
}
