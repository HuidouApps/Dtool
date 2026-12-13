package dev.huidou.dbtool.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import dev.huidou.db.aidl.IDatabaseService
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 旧包名（dev.huidou.util）的数据库服务客户端。
 *
 * 包名迁移只改了 applicationId / namespace，AIDL 描述符 `dev.huidou.db.aidl.IDatabaseService`
 * 未变，所以新包可以直接绑定旧包导出的 DatabaseService，读取旧应用沙箱里的数据库。
 * 只暴露迁移所需的只读能力，写操作一律走本应用的服务，避免误改旧应用数据。
 */
class LegacyDatabaseClient(private val context: Context) {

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

    fun isConnected(): Boolean = service != null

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

    // ==================== 只读查询 ====================

    /** 旧应用沙箱内所有 .sqlite 数据库（含后缀） */
    fun getDatabases(): List<String> {
        return try {
            service?.getDatabases() ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting databases", e)
            emptyList()
        }
    }

    /** 指定数据库中的所有表 */
    fun getTables(dbName: String): List<String> {
        return try {
            service?.getTables(dbName) ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting tables in $dbName", e)
            emptyList()
        }
    }

    /** 表结构：cid / name / type / notnull / dflt_value / pk / autoincrement */
    fun getTableStructure(dbName: String, tableName: String): List<Map<String, Any?>> {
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

    /** 全量读取表数据（值为 Long / Double / String / null，BLOB 会被序列化为字符串） */
    fun queryAll(dbName: String, tableName: String): List<Map<String, Any?>> {
        return try {
            val jsonStr = service?.queryData(dbName, tableName, null, null, null, null) ?: "[]"
            val jsonArray = JSONArray(jsonStr)
            val rows = mutableListOf<Map<String, Any?>>()
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val row = mutableMapOf<String, Any?>()
                obj.keys().forEach { key ->
                    val value = obj.get(key)
                    row[key] = if (value == JSONObject.NULL) null else value
                }
                rows.add(row)
            }
            rows
        } catch (e: Exception) {
            Log.e(TAG, "Error querying $tableName", e)
            emptyList()
        }
    }
}
