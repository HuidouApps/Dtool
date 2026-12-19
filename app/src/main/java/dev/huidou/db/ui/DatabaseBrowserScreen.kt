package dev.huidou.db.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import android.util.Log
import dev.huidou.db.util.BundledSqlite
import dev.huidou.db.util.DatabaseFiles
import dev.huidou.dbtool.R
import java.io.File
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import android.widget.Toast

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DatabaseBrowserScreen(
    onMenuClick: () -> Unit = {}
) {
    val context = LocalContext.current
    // 提前解析字符串资源，避免在事件回调中用 LocalContext 读取（配置变化时会失效）
    val msgDatabaseListRefreshed = stringResource(R.string.msg_database_list_refreshed)
    
    var databases by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedDatabase by remember { mutableStateOf<String?>(null) }
    var tables by remember { mutableStateOf<List<String>>(emptyList()) }
    
    // 加载数据库列表
    LaunchedEffect(Unit) {
        databases = getDatabaseList(context)
    }
    
    // 当选择数据库时，加载表列表
    LaunchedEffect(selectedDatabase) {
        if (selectedDatabase != null) {
            tables = getTableList(context, selectedDatabase!!)
        } else {
            tables = emptyList()
        }
    }
    
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { 
                    Column {
                        Text(stringResource(R.string.title_database_list))
                        Text(
                            text = if (selectedDatabase != null) stringResource(R.string.label_current_database, selectedDatabase!!) else stringResource(R.string.label_select_database),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                navigationIcon = {
                    // 点击呼出侧栏，长按刷新数据库列表
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .combinedClickable(
                                onClick = onMenuClick,
                                onLongClick = {
                                    databases = getDatabaseList(context)
                                    Toast.makeText(context, msgDatabaseListRefreshed, Toast.LENGTH_SHORT).show()
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_list),
                            contentDescription = stringResource(R.string.cd_open_settings)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // 左侧：数据库列表
            Column(
                modifier = Modifier
                    .width(200.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Text(
                    text = stringResource(R.string.label_database),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(16.dp)
                )
                
                HorizontalDivider()
                
                LazyColumn {
                    items(databases) { dbName ->
                        val isSelected = dbName == selectedDatabase
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .clip(CardDefaults.shape)
                                .clickable { selectedDatabase = dbName },
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected) 
                                    MaterialTheme.colorScheme.primaryContainer 
                                else 
                                    MaterialTheme.colorScheme.surface
                            )
                        ) {
                            Text(
                                text = dbName,
                                modifier = Modifier.padding(12.dp),
                                style = if (isSelected) 
                                    MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                else 
                                    MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
            
            // 右侧：数据表列表
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(16.dp)
            ) {
                Text(
                    text = stringResource(R.string.label_table_count, tables.size),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
                
                if (selectedDatabase == null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.hint_select_database))
                    }
                } else if (tables.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.label_no_tables))
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(tables) { tableName ->
                            Card(
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    Text(
                                        text = tableName,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 获取所有数据库文件列表
 */
private fun getDatabaseList(context: android.content.Context): List<String> {
    val dbPath = DatabaseFiles.databaseDirectory(context)
    return dbPath?.listFiles { file ->
        file.isFile && DatabaseFiles.isDatabaseFileName(file.name)
    }?.map { it.name }?.sorted() ?: emptyList()
}

/**
 * 获取指定数据库中的所有表名
 */
private fun getTableList(context: android.content.Context, dbName: String): List<String> {
    return try {
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists()) {
            return emptyList()
        }

        // 统一走 bundled SQLite（可写连接会自动恢复热日志 / WAL），
        // 只读打开带 -journal 的库可能失败
        BundledSqlite.use(dbFile.absolutePath) { connection ->
            val tables = mutableListOf<String>()
            connection.prepare(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'android_%' AND name NOT LIKE 'sqlite_%'"
            ).use { statement ->
                while (statement.step()) {
                    tables.add(statement.getText(0))
                }
            }
            tables.sorted()
        }
    } catch (e: Exception) {
        Log.e("DatabaseBrowserScreen", "Error getting tables for $dbName", e)
        emptyList()
    }
}
