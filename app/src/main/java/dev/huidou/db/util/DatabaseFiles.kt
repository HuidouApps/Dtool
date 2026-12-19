package dev.huidou.db.util

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * 数据库文件识别与命名辅助。
 *
 * 新建数据库统一生成 .sqlite；手动导入（系统文件选择器 / MT 文件提供器）可能带入
 * .db / .sqlite3 等常见 SQLite 后缀，列表需要一并能识别。
 * SQLite 的 -journal / -wal / -shm 属于附属文件，不单独作为数据库显示。
 */
internal object DatabaseFiles {

    /** SQLite 附属文件后缀 */
    val SIDECAR_SUFFIXES = listOf("-journal", "-wal", "-shm")

    /** 列表可识别的 SQLite 数据库文件后缀（小写） */
    private val DATABASE_EXTENSIONS = listOf(".sqlite", ".db", ".sqlite3", ".db3")

    /** name 为附属文件时返回其规范后缀（-journal / -wal / -shm），否则返回 null */
    fun sidecarSuffix(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        return SIDECAR_SUFFIXES.firstOrNull { lower.endsWith(it) }
    }

    /** 文件是否为可显示的数据库主文件 */
    fun isDatabaseFileName(name: String): Boolean {
        if (sidecarSuffix(name) != null) return false
        val lower = name.lowercase(Locale.ROOT)
        return DATABASE_EXTENSIONS.any { lower.endsWith(it) }
    }

    /** 新建数据库时的文件名规范化：统一生成 .sqlite 后缀 */
    fun normalizeCreatedName(name: String): String {
        val trimmed = name.trim()
        val base = if (trimmed.endsWith(".db", ignoreCase = true)) {
            trimmed.dropLast(3)
        } else {
            trimmed
        }
        return if (base.endsWith(".sqlite", ignoreCase = true)) base else "$base.sqlite"
    }

    /** 应用 databases 目录 */
    fun databaseDirectory(context: Context): File? =
        context.getDatabasePath("dummy").parentFile
}
