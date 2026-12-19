package dev.huidou.dbtool.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import dev.huidou.db.aidl.IDatabaseService
import dev.huidou.db.util.BundledSqlite
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 旧包名（dev.huidou.util）的数据库服务客户端。
 *
 * 包名迁移只改了 applicationId / namespace，AIDL 描述符 `dev.huidou.db.aidl.IDatabaseService`
 * 未变，所以新包可以直接绑定旧包导出的 DatabaseService，读取甚至直接读写旧应用沙箱里的数据库。
 *
 * 实现 [DatabaseAccess] 后与 [dev.huidou.dbtool.provider.UniversalDatabaseClient] 可互换：
 * 既用于一次性导入迁移，也用于「直接管理旧版数据源」。
 */
class LegacyDatabaseClient(private val context: Context) : DatabaseAccess {

    companion object {
        private const val TAG = "LegacyDatabaseClient"

        /** 迁移前的应用包名 */
        const val LEGACY_PACKAGE = "dev.huidou.util"

        /** 旧包中 DatabaseService 的全限定类名（沿用 aqq 时期包名） */
        private const val LEGACY_SERVICE_CLASS = "dev.huidou.db.service.DatabaseService"

        /** 旧版是否仍安装（包可见性依赖 manifest 中的 <queries> 声明） */
        fun isInstalled(context: Context): Boolean {
            return try {
                context.packageManager.getPackageInfo(LEGACY_PACKAGE, 0)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
        }
    }

    private var service: IDatabaseService? = null
    private var connection: ServiceConnection? = null
    private var bound = false

    override fun isServiceConnected(): Boolean = service != null

    /**
     * 绑定旧版 DatabaseService，在 [timeoutMs] 内建立连接。
     * 旧版未安装、服务未导出或接口不兼容时返回 false。
     */
    suspend fun connect(timeoutMs: Long = 5_000L): Boolean {
        if (service != null) return true
        if (!isInstalled(context)) return false
        // 清理上次超时/中断遗留的绑定，避免重复 bind 泄漏
        disconnect()

        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                Log.d(TAG, "Connected to $name")
                service = IDatabaseService.Stub.asInterface(binder)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.w(TAG, "Disconnected from $name")
                service = null
            }

            override fun onBindingDied(name: ComponentName?) {
                Log.e(TAG, "Binding died: $name")
                service = null
            }

            override fun onNullBinding(name: ComponentName?) {
                Log.e(TAG, "Null binding: $name")
                service = null
            }
        }

        val intent = Intent().setComponent(ComponentName(LEGACY_PACKAGE, LEGACY_SERVICE_CLASS))
        bound = try {
            context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        } catch (e: Exception) {
            Log.e(TAG, "bindService failed", e)
            false
        }
        if (!bound) {
            return false
        }
        connection = conn

        val connected = withTimeoutOrNull(timeoutMs) {
            while (service == null) delay(50)
            true
        } ?: false
        if (!connected) {
            disconnect()
        }
        return connected
    }

    fun disconnect() {
        if (bound) {
            try {
                context.unbindService(connection!!)
            } catch (e: Exception) {
                Log.e(TAG, "unbindService failed", e)
            }
        }
        bound = false
        service = null
        connection = null
    }

    // ==================== 数据库级操作 ====================

    /** 旧应用沙箱内所有 .sqlite 数据库（含后缀），供导入选择使用 */
    fun getDatabaseNames(): List<String> {
        return try {
            service?.getDatabases() ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting databases", e)
            emptyList()
        }
    }

    /**
     * AIDL 只返回库名，没有单库大小与修改时间，这里补齐为统一的列表结构，
     * size / last_modified 固定为 0，由 UI 按数据源降级展示。
     */
    override fun getDatabases(): List<Map<String, Any?>> {
        return getDatabaseNames().map { name ->
            mapOf<String, Any?>(
                "name" to name,
                "size" to 0L,
                "last_modified" to 0L
            )
        }
    }

    override fun createDatabase(dbName: String): Boolean {
        return try {
            service?.createDatabase(dbName) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error creating database: $dbName", e)
            false
        }
    }

    override fun deleteDatabase(dbName: String): Boolean {
        return try {
            service?.deleteDatabase(dbName) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting database: $dbName", e)
            false
        }
    }

    override fun renameDatabase(oldName: String, newName: String): Boolean {
        return try {
            service?.renameDatabase(oldName, newName) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error renaming database: $oldName -> $newName", e)
            false
        }
    }

    override fun getDatabasesTotalSize(): Long {
        return try {
            service?.getDatabasesTotalSize() ?: 0L
        } catch (e: Exception) {
            Log.e(TAG, "Error getting total size", e)
            0L
        }
    }

    // ==================== 表级操作 ====================

    override fun getTables(dbName: String): List<String> {
        return try {
            service?.getTables(dbName) ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting tables in $dbName", e)
            emptyList()
        }
    }

    override fun createTable(dbName: String, tableName: String, columns: String): Boolean {
        return try {
            service?.createTable(dbName, tableName, columns) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error creating table: $tableName", e)
            false
        }
    }

    override fun dropTable(dbName: String, tableName: String): Boolean {
        return try {
            service?.dropTable(dbName, tableName) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error dropping table: $tableName", e)
            false
        }
    }

    /** 表结构：cid / name / type / notnull / dflt_value / pk / autoincrement */
    override fun getTableStructure(dbName: String, tableName: String): List<Map<String, Any?>> {
        return try {
            val jsonStr = service?.getTableStructure(dbName, tableName) ?: "[]"
            val jsonArray = JSONArray(jsonStr)
            val columns = mutableListOf<Map<String, Any?>>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                columns.add(
                    mapOf(
                        "cid" to obj.getInt("cid"),
                        "name" to obj.getString("name"),
                        "type" to obj.getString("type"),
                        "notnull" to obj.getInt("notnull"),
                        "dflt_value" to if (obj.isNull("dflt_value")) null else obj.getString("dflt_value"),
                        "pk" to obj.getInt("pk"),
                        "autoincrement" to obj.optBoolean("autoincrement", false)
                    )
                )
            }
            columns
        } catch (e: Exception) {
            Log.e(TAG, "Error getting structure of $tableName", e)
            emptyList()
        }
    }

    // ==================== 数据级操作 ====================

    override fun queryData(
        dbName: String,
        tableName: String,
        columns: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        orderBy: String?
    ): List<Map<String, Any?>> {
        return try {
            val columnsStr = columns?.joinToString(",")
            val argsStr = selectionArgs?.joinToString(",")
            val jsonStr = service?.queryData(
                dbName, tableName, columnsStr, selection, argsStr, orderBy
            ) ?: "[]"
            parseRows(jsonStr)
        } catch (e: Exception) {
            Log.e(TAG, "Error querying $tableName", e)
            emptyList()
        }
    }

    /** 全量读取表数据（值为 Long / Double / String / null，BLOB 会被序列化为字符串） */
    fun queryAll(dbName: String, tableName: String): List<Map<String, Any?>> {
        return queryData(dbName, tableName, null, null, null, null)
    }

    override fun queryDataPaged(
        dbName: String,
        tableName: String,
        limit: Int,
        offset: Int,
        columns: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        orderBy: String?
    ): PagedData {
        // 旧版服务只提供全量查询接口，客户端本地切片分页
        val all = queryData(dbName, tableName, columns, selection, selectionArgs, orderBy)
        val from = offset.coerceAtLeast(0)
        val rows = if (from >= all.size) {
            emptyList()
        } else {
            all.subList(from, minOf(from + limit.coerceAtLeast(0), all.size)).toList()
        }
        return PagedData(rows, all.size.toLong())
    }

    override fun insertData(dbName: String, tableName: String, values: Map<String, Any?>): Boolean {
        return try {
            val json = JSONObject()
            values.forEach { (key, value) -> json.put(key, value) }
            service?.insertData(dbName, tableName, json.toString()) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error inserting data into $tableName", e)
            false
        }
    }

    override fun updateData(
        dbName: String,
        tableName: String,
        values: Map<String, Any?>,
        whereClause: String,
        whereArgs: Array<String>
    ): Boolean {
        return try {
            val json = JSONObject()
            values.forEach { (key, value) -> json.put(key, value) }
            val argsStr = whereArgs.joinToString(",")
            service?.updateData(dbName, tableName, json.toString(), whereClause, argsStr) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error updating data in $tableName", e)
            false
        }
    }

    override fun deleteData(
        dbName: String,
        tableName: String,
        whereClause: String,
        whereArgs: Array<String>
    ): Boolean {
        return try {
            val argsStr = whereArgs.joinToString(",")
            service?.deleteData(dbName, tableName, whereClause, argsStr) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Error deleting data from $tableName", e)
            false
        }
    }

    private fun parseRows(jsonStr: String): List<Map<String, Any?>> {
        val jsonArray = JSONArray(jsonStr)
        val rows = mutableListOf<Map<String, Any?>>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.getJSONObject(i)
            val row = mutableMapOf<String, Any?>()
            obj.keys().forEach { key ->
                val value = obj.get(key)
                row[key] = if (value == JSONObject.NULL) null else BundledSqlite.safeCellValue(value)
            }
            rows.add(row)
        }
        return rows
    }
}
