package dev.huidou.dbtool.service

/**
 * 数据库访问抽象。
 *
 * 本应用 DatabaseService 与旧包（dev.huidou.util）的 DatabaseService 共用同一套 AIDL 接口，
 * UI 层只依赖本接口，即可在本应用与旧版应用两个数据源之间切换。
 */
interface DatabaseAccess {
    fun isServiceConnected(): Boolean

    /** 数据库列表：name / size / last_modified（旧版数据源不提供后两者，固定为 0） */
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

/** 数据库管理页当前操作的数据源 */
enum class DatabaseSource {
    /** 本应用沙箱（dev.huidou.dbtool） */
    LOCAL,

    /** 旧版应用沙箱（dev.huidou.util），经 AIDL 直接读写 */
    LEGACY
}
