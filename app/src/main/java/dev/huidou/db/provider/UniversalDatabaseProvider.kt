package dev.huidou.db.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import dev.huidou.db.util.BundledSqlite

/**
 * 通用数据库管理 ContentProvider
 * 支持：
 * - 数据库列表查询
 * - 数据表 CRUD
 * - 表结构管理（字段定义）
 * - 数据记录 CRUD
 *
 * SQL 执行统一走 bundled SQLite（androidx.sqlite:sqlite-bundled），与 DatabaseService 保持一致。
 */
class UniversalDatabaseProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "dev.huidou.dbtool.universal"

        // URI 路径
        const val PATH_DATABASES = "databases"
        const val PATH_TABLES = "tables"
        const val PATH_TABLE_STRUCTURE = "table_structure"
        const val PATH_DATA = "data"

        // URI Matcher 代码
        private const val DATABASES = 1
        private const val TABLES = 2
        private const val TABLES_IN_DB = 3
        private const val TABLE_STRUCTURE = 4
        private const val DATA_QUERY = 5
        private const val DATA_INSERT = 6
        private const val DATA_UPDATE = 7
        private const val DATA_DELETE = 8

        private val uriMatcher = UriMatcher(UriMatcher.NO_MATCH).apply {
            addURI(AUTHORITY, PATH_DATABASES, DATABASES)
            addURI(AUTHORITY, PATH_TABLES, TABLES)
            addURI(AUTHORITY, "$PATH_DATABASES/*/tables", TABLES_IN_DB)
            addURI(AUTHORITY, "$PATH_DATABASES/*/tables/*", TABLE_STRUCTURE)
            addURI(AUTHORITY, "$PATH_DATA/*/*", DATA_QUERY)
        }

        /**
         * 规范化数据库文件名：统一使用 .sqlite 后缀，
         * 未指定后缀或误用 .db 时自动转换为 .sqlite（列表只收录 .sqlite）
         */
        private fun normalizeDatabaseFileName(name: String): String {
            val trimmed = name.trim()
            val base = if (trimmed.endsWith(".db", ignoreCase = true)) {
                trimmed.dropLast(3)
            } else {
                trimmed
            }
            return if (base.endsWith(".sqlite", ignoreCase = true)) base else "$base.sqlite"
        }
    }

    override fun onCreate(): Boolean {
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val context = context ?: return null

        return when (uriMatcher.match(uri)) {
            DATABASES -> {
                // 查询所有数据库
                queryDatabases(context)
            }
            TABLES_IN_DB -> {
                // 查询指定数据库的所有表
                val dbName = uri.pathSegments[1]
                queryTables(context, dbName)
            }
            TABLE_STRUCTURE -> {
                // 查询表结构
                val dbName = uri.pathSegments[1]
                val tableName = uri.pathSegments[3]
                queryTableStructure(context, dbName, tableName)
            }
            DATA_QUERY -> {
                // 查询数据
                val dbName = uri.pathSegments[1]
                val tableName = uri.pathSegments[2]
                queryData(context, dbName, tableName, projection, selection, selectionArgs, sortOrder)
            }
            else -> null
        }
    }

    override fun getType(uri: Uri): String? {
        return when (uriMatcher.match(uri)) {
            DATABASES -> "vnd.android.cursor.dir/vnd.$AUTHORITY.databases"
            TABLES_IN_DB -> "vnd.android.cursor.dir/vnd.$AUTHORITY.tables"
            TABLE_STRUCTURE -> "vnd.android.cursor.dir/vnd.$AUTHORITY.structure"
            DATA_QUERY -> "vnd.android.cursor.dir/vnd.$AUTHORITY.data"
            else -> null
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val context = context ?: return null

        return when (uriMatcher.match(uri)) {
            DATABASES -> {
                // 创建数据库
                val dbName = values?.getAsString("name") ?: return null
                createDatabase(context, dbName)
            }
            TABLES_IN_DB -> {
                // 创建表
                val dbName = uri.pathSegments[1]
                val tableName = values?.getAsString("table_name") ?: return null
                val columns = values.getAsString("columns") ?: return null
                createTable(context, dbName, tableName, columns)
            }
            DATA_QUERY -> {
                // 插入数据
                val dbName = uri.pathSegments[1]
                val tableName = uri.pathSegments[2]
                insertData(context, dbName, tableName, values)
            }
            else -> null
        }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val context = context ?: return 0

        return when (uriMatcher.match(uri)) {
            DATABASES -> {
                // 删除数据库
                val dbName = selectionArgs?.getOrNull(0) ?: return 0
                if (deleteDatabase(context, dbName)) 1 else 0
            }
            TABLES_IN_DB -> {
                // 删除表
                val dbName = uri.pathSegments[1]
                val tableName = selectionArgs?.getOrNull(0) ?: return 0
                if (dropTable(context, dbName, tableName)) 1 else 0
            }
            DATA_QUERY -> {
                // 删除数据
                val dbName = uri.pathSegments[1]
                val tableName = uri.pathSegments[2]
                deleteData(context, dbName, tableName, selection, selectionArgs)
            }
            else -> 0
        }
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        val context = context ?: return 0

        return when (uriMatcher.match(uri)) {
            DATA_QUERY -> {
                // 更新数据
                val dbName = uri.pathSegments[1]
                val tableName = uri.pathSegments[2]
                updateData(context, dbName, tableName, values, selection, selectionArgs)
            }
            else -> 0
        }
    }

    // ==================== 数据库操作 ====================

    private fun queryDatabases(context: android.content.Context): Cursor {
        val dbPath = context.getDatabasePath("dummy").parentFile
        val databases = dbPath?.listFiles { file ->
            file.name.endsWith(".sqlite")
        }?.map { it.name }?.sorted() ?: emptyList()

        val cursor = MatrixCursor(arrayOf("name", "size", "last_modified"))
        databases.forEach { dbName ->
            val dbFile = context.getDatabasePath(dbName)
            val row = cursor.newRow()
            row.add("name", dbName)
            row.add("size", dbFile.length())
            row.add("last_modified", dbFile.lastModified())
        }
        return cursor
    }

    private fun createDatabase(context: android.content.Context, dbName: String): Uri? {
        return try {
            val fileName = normalizeDatabaseFileName(dbName)
            val dbFile = context.getDatabasePath(fileName)
            dbFile.parentFile?.mkdirs()
            // 打开即创建（bundled SQLite 不依赖 framework 的 openOrCreateDatabase）
            BundledSqlite.use(dbFile.absolutePath) { _ -> }
            Uri.parse("content://$AUTHORITY/$PATH_DATABASES/$fileName")
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun deleteDatabase(context: android.content.Context, dbName: String): Boolean {
        return try {
            context.deleteDatabase(dbName)
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    // ==================== 表操作 ====================

    private fun queryTables(context: android.content.Context, dbName: String): Cursor {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists()) {
                return MatrixCursor(arrayOf("name"))
            }

            BundledSqlite.use(dbFile.absolutePath) { connection ->
                val result = MatrixCursor(arrayOf("name"))
                connection.prepare(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%' AND name NOT LIKE 'sqlite_%'"
                ).use { statement ->
                    while (statement.step()) {
                        result.newRow().add("name", statement.getText(0))
                    }
                }
                result
            }
        } catch (e: Exception) {
            e.printStackTrace()
            MatrixCursor(arrayOf("name"))
        }
    }

    private fun createTable(
        context: android.content.Context,
        dbName: String,
        tableName: String,
        columns: String
    ): Uri? {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            dbFile.parentFile?.mkdirs()
            BundledSqlite.use(dbFile.absolutePath) { connection ->
                BundledSqlite.exec(
                    connection,
                    "CREATE TABLE IF NOT EXISTS ${BundledSqlite.quote(tableName)} ($columns)"
                )
            }
            Uri.parse("content://$AUTHORITY/$PATH_DATABASES/$dbName/tables/$tableName")
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun dropTable(context: android.content.Context, dbName: String, tableName: String): Boolean {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists()) {
                return false
            }
            BundledSqlite.use(dbFile.absolutePath) { connection ->
                BundledSqlite.exec(connection, "DROP TABLE IF EXISTS ${BundledSqlite.quote(tableName)}")
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    // ==================== 表结构查询 ====================

    private fun queryTableStructure(
        context: android.content.Context,
        dbName: String,
        tableName: String
    ): Cursor {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists()) {
                return MatrixCursor(arrayOf("cid", "name", "type", "notnull", "dflt_value", "pk"))
            }

            BundledSqlite.use(dbFile.absolutePath) { connection ->
                val result = MatrixCursor(arrayOf("cid", "name", "type", "notnull", "dflt_value", "pk"))
                connection.prepare("PRAGMA table_info(${BundledSqlite.quote(tableName)})").use { statement ->
                    while (statement.step()) {
                        val row = result.newRow()
                        row.add("cid", statement.getInt(0))
                        row.add("name", statement.getText(1))
                        row.add("type", statement.getText(2))
                        row.add("notnull", statement.getInt(3))
                        row.add("dflt_value", if (statement.isNull(4)) null else statement.getText(4))
                        row.add("pk", statement.getInt(5))
                    }
                }
                result
            }
        } catch (e: Exception) {
            e.printStackTrace()
            MatrixCursor(arrayOf("cid", "name", "type", "notnull", "dflt_value", "pk"))
        }
    }

    // ==================== 数据操作 ====================

    private fun queryData(
        context: android.content.Context,
        dbName: String,
        tableName: String,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists()) {
                return null
            }

            val columns = projection?.filter { it.isNotBlank() }
            val sql = buildString {
                append("SELECT ")
                append(
                    if (columns.isNullOrEmpty()) "*"
                    else columns.joinToString(", ") { BundledSqlite.quote(it) }
                )
                append(" FROM ").append(BundledSqlite.quote(tableName))
                if (!selection.isNullOrBlank()) append(" WHERE ").append(selection)
                if (!sortOrder.isNullOrBlank()) append(" ORDER BY ").append(sortOrder)
            }

            BundledSqlite.use(dbFile.absolutePath) { connection ->
                connection.prepare(sql).use { statement ->
                    selectionArgs?.forEachIndexed { index, arg -> statement.bindText(index + 1, arg) }
                    val columnNames = statement.getColumnNames()
                    val result = MatrixCursor(columnNames.toTypedArray())
                    while (statement.step()) {
                        val row = result.newRow()
                        columnNames.forEachIndexed { index, name ->
                            row.add(name, BundledSqlite.readValue(statement, index))
                        }
                    }
                    result
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun insertData(
        context: android.content.Context,
        dbName: String,
        tableName: String,
        values: ContentValues?
    ): Uri? {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists() || values == null) {
                return null
            }

            val entries = values.valueSet().toList()
            if (entries.isEmpty()) {
                return null
            }
            val keys = entries.map { BundledSqlite.quote(it.key) }
            val sql = "INSERT INTO ${BundledSqlite.quote(tableName)} (${keys.joinToString(", ")}) VALUES (${keys.indices.joinToString(", ") { "?" }})"

            BundledSqlite.use(dbFile.absolutePath) { connection ->
                connection.prepare(sql).use { statement ->
                    entries.forEachIndexed { index, entry ->
                        BundledSqlite.bindValue(statement, index + 1, entry.value)
                    }
                    statement.step()
                }
                val id = BundledSqlite.lastInsertRowId(connection)
                if (id > 0) {
                    Uri.parse("content://$AUTHORITY/$PATH_DATA/$dbName/$tableName/$id")
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun updateData(
        context: android.content.Context,
        dbName: String,
        tableName: String,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists() || values == null) {
                return 0
            }

            val entries = values.valueSet().toList()
            if (entries.isEmpty()) {
                return 0
            }
            val sql = buildString {
                append("UPDATE ").append(BundledSqlite.quote(tableName))
                append(" SET ").append(entries.joinToString(", ") { "${BundledSqlite.quote(it.key)} = ?" })
                if (!selection.isNullOrBlank()) append(" WHERE ").append(selection)
            }

            BundledSqlite.use(dbFile.absolutePath) { connection ->
                connection.prepare(sql).use { statement ->
                    entries.forEachIndexed { index, entry ->
                        BundledSqlite.bindValue(statement, index + 1, entry.value)
                    }
                    selectionArgs?.forEachIndexed { index, arg ->
                        statement.bindText(entries.size + index + 1, arg)
                    }
                    statement.step()
                }
                BundledSqlite.changedRows(connection).toInt()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            0
        }
    }

    private fun deleteData(
        context: android.content.Context,
        dbName: String,
        tableName: String,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int {
        return try {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists()) {
                return 0
            }

            val sql = buildString {
                append("DELETE FROM ").append(BundledSqlite.quote(tableName))
                if (!selection.isNullOrBlank()) append(" WHERE ").append(selection)
            }

            BundledSqlite.use(dbFile.absolutePath) { connection ->
                connection.prepare(sql).use { statement ->
                    selectionArgs?.forEachIndexed { index, arg -> statement.bindText(index + 1, arg) }
                    statement.step()
                }
                BundledSqlite.changedRows(connection).toInt()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            0
        }
    }
}
