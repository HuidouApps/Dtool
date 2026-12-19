package dev.huidou.db.util

import androidx.sqlite.SQLITE_DATA_BLOB
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_TEXT
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import org.json.JSONArray
import org.json.JSONObject

/**
 * 打包版 SQLite（androidx.sqlite:sqlite-bundled）访问辅助。
 *
 * 数据库管理工具统一走 bundled 引擎，SQL 能力（JSON、FTS5、窗口函数等）不随系统 SQLite 版本变化；
 * 应用自身的 Room 数据库仍使用 framework SQLite，两者互不影响。
 */
internal object BundledSqlite {

    /** 单单元格文本最大长度：超出截断，避免大字段撑爆 AIDL JSON 与 Compose 文本布局 */
    const val MAX_CELL_TEXT_CHARS = 2048

    /** 全局复用的 driver，内部按需创建/复用连接 */
    private val driver = BundledSQLiteDriver()

    /** 打开数据库（不存在时创建），执行 block 后自动关闭连接 */
    fun <T> use(path: String, block: (SQLiteConnection) -> T): T {
        val connection = driver.open(path)
        return try {
            block(connection)
        } finally {
            connection.close()
        }
    }

    /** 执行无结果集的 SQL */
    fun exec(connection: SQLiteConnection, sql: String) {
        connection.execSQL(sql)
    }

    /** 反引号引用标识符（内部反引号转义） */
    fun quote(identifier: String): String = "`${identifier.replace("`", "``")}`"

    /** 查询第一行第一列（Long），无结果返回 0 */
    fun queryLong(connection: SQLiteConnection, sql: String, vararg args: String): Long {
        connection.prepare(sql).use { statement ->
            args.forEachIndexed { index, arg -> statement.bindText(index + 1, arg) }
            return if (statement.step()) statement.getLong(0) else 0L
        }
    }

    /** 当前连接最后一次 INSERT 的 rowid */
    fun lastInsertRowId(connection: SQLiteConnection): Long =
        queryLong(connection, "SELECT last_insert_rowid()")

    /** 当前连接上一条 INSERT/UPDATE/DELETE 影响的行数 */
    fun changedRows(connection: SQLiteConnection): Long =
        queryLong(connection, "SELECT changes()")

    /** 绑定 JSON / ContentValues 中的任意值 */
    fun bindValue(statement: SQLiteStatement, index: Int, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> statement.bindNull(index)
            is Boolean -> statement.bindLong(index, if (value) 1L else 0L)
            is Int -> statement.bindLong(index, value.toLong())
            is Long -> statement.bindLong(index, value)
            is Double -> statement.bindDouble(index, value)
            is Float -> statement.bindDouble(index, value.toDouble())
            is ByteArray -> statement.bindBlob(index, value)
            else -> statement.bindText(index, value.toString())
        }
    }

    /** 读取列值，类型映射与 android.database.Cursor 的 FIELD_TYPE_* 一致 */
    fun readValue(statement: SQLiteStatement, index: Int): Any? = when (statement.getColumnType(index)) {
        SQLITE_DATA_INTEGER -> statement.getLong(index)
        SQLITE_DATA_FLOAT -> statement.getDouble(index)
        SQLITE_DATA_TEXT -> statement.getText(index)
        SQLITE_DATA_BLOB -> statement.getBlob(index)
        else -> null
    }

    /**
     * 单元格值安全化，避免大表全量序列化/渲染时内存暴涨：
     * - BLOB 转为摘要字符串（ByteArray 直接放进 JSONObject 会被展开成庞大的数字数组）
     * - JSONArray / 超长文本截断并标注原长度
     */
    fun safeCellValue(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is ByteArray -> "<BLOB ${value.size} 字节>"
        is JSONArray -> "<数组 ${value.length()} 项>"
        is JSONObject -> value.toString().take(MAX_CELL_TEXT_CHARS)
        is String -> if (value.length > MAX_CELL_TEXT_CHARS) {
            value.take(MAX_CELL_TEXT_CHARS) + "…（共 ${value.length} 字符）"
        } else value
        else -> value
    }
}
