package dev.huidou.dbtool.service

/**
 * 数据库访问抽象。
 *
 * 本应用 DatabaseService 与旧包（dev.huidou.util）的 DatabaseService 共用同一套 AIDL 接口，
 * UI 层只依赖本接口，即可在本应用与旧版应用两个数据源之间切换。
 */
interface DatabaseAccess {
    fun isServiceConnected(): Boolean

    /** 数据库列表：name / size / last_modified（拿不到文件元数据时后两者为 0，由 UI 展示占位符） */
    fun getDatabases(): List<Map<String, Any?>>

    fun createDatabase(dbName: String): Boolean
    fun deleteDatabase(dbName: String): Boolean
    fun renameDatabase(oldName: String, newName: String): Boolean
    fun getDatabasesTotalSize(): Long

    fun getTables(dbName: String): List<String>
    fun createTable(dbName: String, tableName: String, columns: String): Boolean
    fun dropTable(dbName: String, tableName: String): Boolean
    fun getTableStructure(dbName: String, tableName: String): List<Map<String, Any?>>

    fun queryData(
        dbName: String,
        tableName: String,
        columns: Array<String>? = null,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        orderBy: String? = null
    ): List<Map<String, Any?>>

    /**
     * 分页查询数据，返回当前页行与总行数。
     * 大表必须走分页读取，避免一次性加载整表导致 OOM。
     */
    fun queryDataPaged(
        dbName: String,
        tableName: String,
        limit: Int,
        offset: Int,
        columns: Array<String>? = null,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        orderBy: String? = null
    ): PagedData

    fun insertData(dbName: String, tableName: String, values: Map<String, Any?>): Boolean
    fun updateData(
        dbName: String,
        tableName: String,
        values: Map<String, Any?>,
        whereClause: String,
        whereArgs: Array<String>
    ): Boolean

    fun deleteData(
        dbName: String,
        tableName: String,
        whereClause: String,
        whereArgs: Array<String>
    ): Boolean
}

/** 分页查询结果：当前页数据与总行数 */
data class PagedData(
    val rows: List<Map<String, Any?>>,
    val total: Long
)

/** 数据库管理页当前操作的数据源 */
enum class DatabaseSource {
    /** 本应用沙箱（dev.huidou.dbtool） */
    LOCAL,

    /** 旧版应用沙箱（dev.huidou.util），经 AIDL 直接读写 */
    LEGACY
}
