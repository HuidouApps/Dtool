package dev.huidou.dbtool.service

import android.util.Log
import dev.huidou.dbtool.provider.UniversalDatabaseClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 迁移进度：当前第几个库 / 共几个库 / 正在复制的表 */
data class ImportProgress(
    val databaseIndex: Int,
    val databaseTotal: Int,
    val databaseName: String,
    val tableName: String
)

/** 单个数据库的迁移结果 */
data class ImportedDatabase(
    val name: String,
    val tables: Int,
    val rows: Int,
    val skipped: Boolean = false,
    val failed: Boolean = false
)

/** 整批迁移结果 */
data class ImportSummary(val databases: List<ImportedDatabase>) {
    val importedCount: Int get() = databases.count { !it.skipped && !it.failed }
    val skippedCount: Int get() = databases.count { it.skipped }
    val failedCount: Int get() = databases.count { it.failed }
    val totalRows: Int get() = databases.sumOf { it.rows }
}

/**
 * 旧版数据库迁移器：经 AIDL 从旧包（dev.huidou.util）读取库 / 表 / 数据，
 * 再写入本应用沙箱。只迁移表结构与行数据，索引、触发器、CHECK / UNIQUE 等表级约束不迁移。
 */
object LegacyDatabaseImporter {

    private const val TAG = "LegacyDBImporter"

    /**
     * 把旧版的指定数据库复制到本应用。
     *
     * - 目标库已存在时整库跳过，不覆盖已有数据
     * - 目标表已存在时跳过该表
     * - 运行在 IO 调度器，[onProgress] 在 IO 线程回调
     */
    suspend fun importDatabases(
        legacy: LegacyDatabaseClient,
        local: UniversalDatabaseClient,
        databaseNames: List<String>,
        onProgress: (ImportProgress) -> Unit
    ): ImportSummary = withContext(Dispatchers.IO) {
        val existing = local.getDatabases()
            .mapNotNull { it["name"] as? String }
            .toSet()

        val results = mutableListOf<ImportedDatabase>()
        databaseNames.forEachIndexed { index, dbName ->
            if (dbName in existing) {
                Log.d(TAG, "Skip existing database: $dbName")
                results.add(ImportedDatabase(dbName, tables = 0, rows = 0, skipped = true))
                return@forEachIndexed
            }
            if (!local.createDatabase(dbName)) {
                Log.w(TAG, "Failed to create database: $dbName")
                results.add(ImportedDatabase(dbName, tables = 0, rows = 0, failed = true))
                return@forEachIndexed
            }

            val localTables = local.getTables(dbName).toMutableSet()
            var tableCount = 0
            var rowCount = 0

            legacy.getTables(dbName).forEach { tableName ->
                onProgress(ImportProgress(index + 1, databaseNames.size, dbName, tableName))
                if (tableName in localTables) {
                    Log.d(TAG, "Skip existing table: $dbName/$tableName")
                    return@forEach
                }
                val definitions = buildColumnDefinitions(legacy.getTableStructure(dbName, tableName))
                if (definitions == null || !local.createTable(dbName, tableName, definitions)) {
                    Log.w(TAG, "Failed to recreate table: $dbName/$tableName")
                    return@forEach
                }
                // 逐行写入：insertData 以 lastInsertRowId > 0 判定成功，
                // WITHOUT ROWID 表会误判为失败，因此按读取行数计，忽略单行返回值。
                val rows = legacy.queryAll(dbName, tableName)
                rows.forEach { row -> local.insertData(dbName, tableName, row) }
                localTables.add(tableName)
                tableCount++
                rowCount += rows.size
                Log.d(TAG, "Imported $dbName/$tableName: ${rows.size} rows")
            }
            results.add(ImportedDatabase(dbName, tableCount, rowCount))
        }
        ImportSummary(results)
    }

    /**
     * 由 PRAGMA table_info 的结果重建 CREATE TABLE 的列定义。
     * 返回 null 表示结构不完整，调用方应跳过该表。
     */
    internal fun buildColumnDefinitions(structure: List<Map<String, Any?>>): String? {
        if (structure.isEmpty()) return null

        val pkColumns = structure
            .filter { ((it["pk"] as? Int) ?: 0) > 0 }
            .sortedBy { (it["pk"] as? Int) ?: 0 }
        val singlePk = pkColumns.size == 1

        val columnDefinitions = structure.map { column ->
            val name = column["name"] as? String ?: return@map null
            val type = (column["type"] as? String).orEmpty().trim()
            val notNull = ((column["notnull"] as? Int) ?: 0) != 0
            val defaultValue = column["dflt_value"] as? String
            val isPk = ((column["pk"] as? Int) ?: 0) > 0
            val autoIncrement = (column["autoincrement"] as? Boolean) == true

            buildString {
                append(quoteIdentifier(name))
                if (type.isNotEmpty()) append(' ').append(type)
                if (isPk && singlePk) {
                    append(" PRIMARY KEY")
                    // AUTOINCREMENT 只对 INTEGER PRIMARY KEY 有效
                    if (autoIncrement && type.uppercase().contains("INTEGER")) {
                        append(" AUTOINCREMENT")
                    }
                }
                // 单列主键本身不接受 NULL，无需重复声明
                if (notNull && !(isPk && singlePk)) append(" NOT NULL")
                if (defaultValue != null) append(" DEFAULT ").append(defaultValue)
            }
        }
        if (columnDefinitions.any { it == null }) return null

        val tableConstraints = if (pkColumns.size > 1) {
            listOf(
                "PRIMARY KEY(" + pkColumns.joinToString(", ") { quoteIdentifier(it["name"] as String) } + ")"
            )
        } else {
            emptyList()
        }
        return (columnDefinitions.filterNotNull() + tableConstraints).joinToString(", ")
    }

    private fun quoteIdentifier(identifier: String): String = "`${identifier.replace("`", "``")}`"
}
