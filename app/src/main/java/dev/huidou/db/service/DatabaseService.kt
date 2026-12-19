package dev.huidou.db.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import dev.huidou.db.aidl.IDatabaseService
import dev.huidou.db.util.BundledSqlite
import dev.huidou.db.util.DatabaseFiles
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 数据库服务 - 通过 AIDL 提供数据库访问（合并自 aqq 模块）
 *
 * SQL 执行统一走 bundled SQLite（androidx.sqlite:sqlite-bundled），
 * 引擎版本不随系统变化，旧设备也能打开使用新特性（JSON、FTS5、STRICT 等）的数据库。
 */
class DatabaseService : Service() {

    companion object {
        private const val TAG = "DatabaseService"
        const val ACTION_BIND = "dev.huidou.dbtool.action.BIND_DATABASE_SERVICE"

        /** 不分页的旧 queryData 接口最多返回的行数，防止大表一次性加载导致 OOM */
        private const val MAX_UNPAGED_ROWS = 1000
    }

    private val binder = object : IDatabaseService.Stub() {

        // ==================== 数据库操作 ====================

        override fun getDatabases(): List<String> {
            return try {
                // 使用 Android 标准 API 获取数据库列表
                val context = this@DatabaseService
                val dbList = context.databaseList()
                    .filter { DatabaseFiles.isDatabaseFileName(it) }
                    .sorted()

                Log.d(TAG, "Found ${dbList.size} databases: ${dbList.joinToString()}")
                dbList
            } catch (e: Exception) {
                Log.e(TAG, "Error getting databases", e)
                emptyList()
            }
        }

        /**
         * 数据库文件元数据（name / size / last_modified）JSON 数组。
         * 追加在 AIDL 末尾：旧版服务不支持该方法，客户端需捕获异常后降级。
         */
        override fun getDatabasesMetadata(): String {
            return try {
                val context = this@DatabaseService
                val result = JSONArray()
                context.databaseList()
                    .filter { DatabaseFiles.isDatabaseFileName(it) }
                    .sorted()
                    .forEach { dbName ->
                        val dbFile = context.getDatabasePath(dbName)
                        result.put(JSONObject().apply {
                            put("name", dbName)
                            put("size", dbFile.length())
                            put("last_modified", dbFile.lastModified())
                        })
                    }
                result.toString()
            } catch (e: Exception) {
                Log.e(TAG, "Error getting databases metadata", e)
                "[]"
            }
        }

        override fun createDatabase(dbName: String): Boolean {
            return try {
                val fileName = DatabaseFiles.normalizeCreatedName(dbName)
                val dbFile = getDatabasePath(fileName)
                dbFile.parentFile?.mkdirs()
                // 打开即创建（bundled SQLite 不依赖 framework 的 openOrCreateDatabase）
                BundledSqlite.use(dbFile.absolutePath) { _ -> }
                Log.d(TAG, "Database created: $fileName")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Error creating database: $dbName", e)
                false
            }
        }

        override fun deleteDatabase(dbName: String): Boolean {
            return try {
                // 必须用 this@DatabaseService 限定，否则这里会递归调用 binder 自身的
                // deleteDatabase（AIDL 方法），造成无限递归直到 StackOverflowError。
                val result = this@DatabaseService.deleteDatabase(dbName)
                Log.d(TAG, "Database deleted: $dbName, result=$result")
                result
            } catch (e: Exception) {
                Log.e(TAG, "Error deleting database: $dbName", e)
                false
            }
        }

        override fun renameDatabase(oldName: String, newName: String): Boolean {
            return try {
                // 校验：非空、不含路径分隔符
                if (oldName.isBlank() || newName.isBlank()) return false
                if (newName.contains('/') || newName.contains('\\')) {
                    Log.w(TAG, "renameDatabase rejected: newName contains path separator: $newName")
                    return false
                }
                if (oldName == newName) return true // 无需重命名

                val oldFile = getDatabasePath(oldName)
                if (!oldFile.exists()) {
                    Log.w(TAG, "renameDatabase rejected: old database not found: $oldName")
                    return false
                }
                val newFile = getDatabasePath(newName)
                if (newFile.exists()) {
                    Log.w(TAG, "renameDatabase rejected: target already exists: $newName")
                    return false
                }

                // 重命名主文件及 sidecar 文件 (-journal/-wal/-shm)，失败则回滚已重命名的文件
                val suffixes = listOf("") + DatabaseFiles.SIDECAR_SUFFIXES
                val moved = mutableListOf<Pair<File, File>>()
                for (suffix in suffixes) {
                    val src = File(oldFile.absolutePath + suffix)
                    if (!src.exists()) continue
                    val dst = File(newFile.absolutePath + suffix)
                    if (!src.renameTo(dst)) {
                        // 回滚已重命名的文件
                        moved.asReversed().forEach { (s, d) -> d.renameTo(s) }
                        Log.w(TAG, "renameDatabase failed to rename: ${src.absolutePath}")
                        return false
                    }
                    moved.add(src to dst)
                }
                Log.d(TAG, "Database renamed: $oldName -> $newName")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Error renaming database: $oldName -> $newName", e)
                false
            }
        }

        override fun getDatabasesTotalSize(): Long {
            return try {
                databaseList()
                    .filter { DatabaseFiles.isDatabaseFileName(it) }
                    .sumOf { getDatabasePath(it).length() }
            } catch (e: Exception) {
                Log.e(TAG, "Error computing databases total size", e)
                0L
            }
        }

        // ==================== 表操作 ====================

        override fun getTables(dbName: String): List<String> {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return emptyList()
                }

                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    val tables = mutableListOf<String>()
                    connection.prepare(
                        "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%' AND name NOT LIKE 'sqlite_%'"
                    ).use { statement ->
                        while (statement.step()) {
                            tables.add(statement.getText(0))
                        }
                    }
                    tables
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error getting tables in database: $dbName", e)
                emptyList()
            }
        }

        override fun createTable(dbName: String, tableName: String, columns: String): Boolean {
            return try {
                val dbFile = getDatabasePath(dbName)
                dbFile.parentFile?.mkdirs()
                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    BundledSqlite.exec(
                        connection,
                        "CREATE TABLE IF NOT EXISTS ${BundledSqlite.quote(tableName)} ($columns)"
                    )
                }
                Log.d(TAG, "Table created: $tableName")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Error creating table: $tableName", e)
                false
            }
        }

        override fun dropTable(dbName: String, tableName: String): Boolean {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    Log.w(TAG, "dropTable rejected: database not found: $dbName")
                    return false
                }
                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    BundledSqlite.exec(connection, "DROP TABLE IF EXISTS ${BundledSqlite.quote(tableName)}")
                }
                Log.d(TAG, "Table dropped: $tableName")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Error dropping table: $tableName", e)
                false
            }
        }

        // ==================== 表结构查询 ====================

        override fun getTableStructure(dbName: String, tableName: String): String {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return "[]"
                }

                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    // 检查该表是否使用了 AUTOINCREMENT（sqlite_sequence 表中存在记录）
                    val isAutoIncrement = try {
                        BundledSqlite.queryLong(
                            connection,
                            "SELECT COUNT(*) FROM sqlite_sequence WHERE name = ?",
                            tableName
                        ) > 0
                    } catch (e: Exception) {
                        false
                    }

                    val result = JSONArray()
                    connection.prepare("PRAGMA table_info(${BundledSqlite.quote(tableName)})").use { statement ->
                        while (statement.step()) {
                            val type = statement.getText(2)
                            val pkValue = statement.getInt(5)
                            val column = JSONObject().apply {
                                put("cid", statement.getInt(0))
                                put("name", statement.getText(1))
                                put("type", type)
                                put("notnull", statement.getInt(3))
                                put("dflt_value", if (statement.isNull(4)) null else statement.getText(4))
                                put("pk", pkValue)
                                // 只有同时满足：表有AUTOINCREMENT + 该列是INTEGER类型主键，才标记为自增列
                                put("autoincrement", isAutoIncrement && pkValue > 0 && type.uppercase().contains("INTEGER"))
                            }
                            result.put(column)
                        }
                    }
                    result.toString()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error getting table structure", e)
                "[]"
            }
        }

        // ==================== 数据操作 ====================

        override fun queryData(
            dbName: String,
            tableName: String,
            columns: String?,
            selection: String?,
            selectionArgs: String?,
            orderBy: String?
        ): String {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return "[]"
                }
                // 旧接口不带分页参数：限制最大返回行数，完整读取请使用 queryDataPaged
                queryRowsJson(
                    dbFile, tableName, columns, selection, selectionArgs, orderBy,
                    MAX_UNPAGED_ROWS, null
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error querying data", e)
                "[]"
            }
        }

        override fun countRows(
            dbName: String,
            tableName: String,
            selection: String?,
            selectionArgs: String?
        ): Long {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return 0L
                }
                val sql = buildString {
                    append("SELECT COUNT(*) FROM ").append(BundledSqlite.quote(tableName))
                    if (!selection.isNullOrBlank()) append(" WHERE ").append(selection)
                }
                val args = parseSelectionArgs(selectionArgs)
                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    connection.prepare(sql).use { statement ->
                        args.forEachIndexed { index, arg -> statement.bindText(index + 1, arg) }
                        if (statement.step()) statement.getLong(0) else 0L
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error counting rows", e)
                0L
            }
        }

        override fun queryDataPaged(
            dbName: String,
            tableName: String,
            columns: String?,
            selection: String?,
            selectionArgs: String?,
            orderBy: String?,
            limit: Int,
            offset: Int
        ): String {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return "[]"
                }
                queryRowsJson(
                    dbFile, tableName, columns, selection, selectionArgs, orderBy,
                    limit, offset
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error paging data", e)
                "[]"
            }
        }

        override fun insertData(dbName: String, tableName: String, values: String): Boolean {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return false
                }

                val json = JSONObject(values)
                val keys = mutableListOf<String>()
                val boundValues = mutableListOf<Any?>()
                json.keys().forEach { key ->
                    keys.add(BundledSqlite.quote(key))
                    boundValues.add(json.get(key))
                }
                if (keys.isEmpty()) {
                    return false
                }
                val placeholders = keys.indices.joinToString(", ") { "?" }
                val sql = "INSERT INTO ${BundledSqlite.quote(tableName)} (${keys.joinToString(", ")}) VALUES ($placeholders)"

                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    connection.prepare(sql).use { statement ->
                        boundValues.forEachIndexed { index, value ->
                            BundledSqlite.bindValue(statement, index + 1, value)
                        }
                        statement.step()
                    }
                    val id = BundledSqlite.lastInsertRowId(connection)
                    Log.d(TAG, "Data inserted with id: $id")
                    id > 0
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error inserting data", e)
                false
            }
        }

        override fun updateData(
            dbName: String,
            tableName: String,
            values: String,
            whereClause: String?,
            whereArgs: String?
        ): Boolean {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return false
                }

                val json = JSONObject(values)
                val setKeys = mutableListOf<String>()
                val setValues = mutableListOf<Any?>()
                json.keys().forEach { key ->
                    setKeys.add("${BundledSqlite.quote(key)} = ?")
                    setValues.add(json.get(key))
                }
                if (setKeys.isEmpty()) {
                    return false
                }
                val args = whereArgs?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                val sql = buildString {
                    append("UPDATE ").append(BundledSqlite.quote(tableName))
                    append(" SET ").append(setKeys.joinToString(", "))
                    if (!whereClause.isNullOrBlank()) append(" WHERE ").append(whereClause)
                }

                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    connection.prepare(sql).use { statement ->
                        setValues.forEachIndexed { index, value ->
                            BundledSqlite.bindValue(statement, index + 1, value)
                        }
                        args.forEachIndexed { index, arg ->
                            statement.bindText(setValues.size + index + 1, arg)
                        }
                        statement.step()
                    }
                    val rows = BundledSqlite.changedRows(connection)
                    Log.d(TAG, "Data updated: $rows rows")
                    rows > 0
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error updating data", e)
                false
            }
        }

        override fun deleteData(
            dbName: String,
            tableName: String,
            whereClause: String?,
            whereArgs: String?
        ): Boolean {
            return try {
                val dbFile = getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    return false
                }

                val args = whereArgs?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                val sql = buildString {
                    append("DELETE FROM ").append(BundledSqlite.quote(tableName))
                    if (!whereClause.isNullOrBlank()) append(" WHERE ").append(whereClause)
                }

                BundledSqlite.use(dbFile.absolutePath) { connection ->
                    connection.prepare(sql).use { statement ->
                        args.forEachIndexed { index, arg -> statement.bindText(index + 1, arg) }
                        statement.step()
                    }
                    val rows = BundledSqlite.changedRows(connection)
                    Log.d(TAG, "Data deleted: $rows rows")
                    rows > 0
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error deleting data", e)
                false
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "=== DatabaseService created ===")
        Log.d(TAG, "ApplicationInfo: ${applicationInfo.packageName}")
    }

    override fun onBind(intent: Intent?): IBinder {
        Log.d(TAG, "DatabaseService bound")
        return binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.d(TAG, "DatabaseService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "DatabaseService destroyed")
    }

    private fun parseSelectionArgs(selectionArgs: String?): List<String> =
        selectionArgs?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    /**
     * 查询数据并序列化为 JSON 数组。
     * [limit] 必填（防止大表无界读取），[offset] 为空时不加 OFFSET（用于旧接口）。
     */
    private fun queryRowsJson(
        dbFile: File,
        tableName: String,
        columns: String?,
        selection: String?,
        selectionArgs: String?,
        orderBy: String?,
        limit: Int,
        offset: Int?
    ): String {
        val projection = columns?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        val sql = buildString {
            append("SELECT ")
            append(
                if (projection.isNullOrEmpty()) "*"
                else projection.joinToString(", ") { BundledSqlite.quote(it) }
            )
            append(" FROM ").append(BundledSqlite.quote(tableName))
            if (!selection.isNullOrBlank()) append(" WHERE ").append(selection)
            if (!orderBy.isNullOrBlank()) append(" ORDER BY ").append(orderBy)
            append(" LIMIT ").append(limit.coerceAtLeast(0))
            if (offset != null) append(" OFFSET ").append(offset.coerceAtLeast(0))
        }
        val args = parseSelectionArgs(selectionArgs)

        return BundledSqlite.use(dbFile.absolutePath) { connection ->
            val result = JSONArray()
            connection.prepare(sql).use { statement ->
                args.forEachIndexed { index, arg -> statement.bindText(index + 1, arg) }
                val columnNames = statement.getColumnNames()
                while (statement.step()) {
                    val row = JSONObject()
                    columnNames.forEachIndexed { index, name ->
                        row.put(
                            name,
                            BundledSqlite.safeCellValue(BundledSqlite.readValue(statement, index))
                                ?: JSONObject.NULL
                        )
                    }
                    result.put(row)
                }
            }
            result.toString()
        }
    }
}
