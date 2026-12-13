package dev.huidou.dbtool.ui.database

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.*
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.huidou.dbtool.R
import dev.huidou.dbtool.provider.UniversalDatabaseClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TableListScreen(
    dbName: String,
    onTableSelected: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val dbClient = remember { UniversalDatabaseClient(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    // 提前解析字符串资源，避免在协程中用 LocalContext 读取（配置变化时会失效）
    val msgTableCreated = stringResource(R.string.msg_table_created)
    val msgTableDeleted = stringResource(R.string.msg_table_deleted)
    val msgDeleteFailed = stringResource(R.string.msg_delete_failed)
    
    var tables by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var tableToDelete by remember { mutableStateOf<String?>(null) }
    var selectedTableIndex by remember { mutableStateOf<Int?>(null) }
    var showActionDialog by remember { mutableStateOf(false) }
    
    fun loadTables(showLoading: Boolean = true) {
        scope.launch {
            if (showLoading) isLoading = true
            
            // 等待服务连接
            var retries = 0
            while (!dbClient.isServiceConnected() && retries < 5) {
                delay(500)
                retries++
            }
            
            tables = dbClient.getTables(dbName)
            isLoading = false
        }
    }
    
    LaunchedEffect(Unit) {
        loadTables()
    }
    
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                title = { 
                    Column {
                        Text(stringResource(R.string.title_table_management))
                        Text(
                            text = if (isLoading) stringResource(R.string.label_loading) else stringResource(R.string.label_database_name_prefix, dbName),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { loadTables() },
                        enabled = !isLoading
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                    }
                    IconButton(onClick = { showCreateDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_create_table))
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp)
        ) {
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(stringResource(R.string.label_loading_table_list))
                    }
                }
            } else if (tables.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.TableChart,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(stringResource(R.string.label_no_table))
                        Text(stringResource(R.string.hint_create_table), style = MaterialTheme.typography.bodySmall)
                        
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = { loadTables() }) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.action_refresh))
                        }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(tables) { index, tableName ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CardDefaults.shape)
                                .combinedClickable(
                                    onClick = { onTableSelected(tableName) },
                                    onLongClick = {
                                        selectedTableIndex = index
                                        showActionDialog = true
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = tableName,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    
    // 创建表对话框
    if (showCreateDialog) {
        CreateTableDialog(
            dbName = dbName,
            dbClient = dbClient,
            onDismiss = { showCreateDialog = false },
            onSuccess = {
                loadTables()
                scope.launch {
                    snackbarHostState.showSnackbar(msgTableCreated)
                }
            }
        )
    }
    
    // 删除确认对话框
    tableToDelete?.let { tableName ->
        AlertDialog(
            onDismissRequest = { tableToDelete = null },
            title = { Text(stringResource(R.string.title_confirm_delete)) },
            text = { Text(stringResource(R.string.msg_confirm_delete_table, tableName)) },
            confirmButton = {
                OutlinedButton(onClick = { tableToDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch {
                        val success = dbClient.dropTable(dbName, tableName)
                        if (success) {
                            loadTables()
                            snackbarHostState.showSnackbar(msgTableDeleted)
                        } else {
                            snackbarHostState.showSnackbar(msgDeleteFailed)
                        }
                    }
                    tableToDelete = null
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        )
    }
    
    // 长按操作选择对话框
    if (showActionDialog && selectedTableIndex != null) {
        AlertDialog(
            onDismissRequest = { 
                showActionDialog = false
                selectedTableIndex = null
            },
            title = { Text(stringResource(R.string.title_select_action)) },
            text = { Text(stringResource(R.string.msg_select_table_action)) },
            confirmButton = {
                OutlinedButton(
                    onClick = {
                        showActionDialog = false
                        selectedTableIndex = null
                    }
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        tableToDelete = tables[selectedTableIndex!!]
                        showActionDialog = false
                        selectedTableIndex = null
                    }
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateTableDialog(
    dbName: String,
    dbClient: UniversalDatabaseClient,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    var tableName by remember { mutableStateOf("") }
    
    // 字段列表
    data class ColumnDef(
        var name: String = "",
        var length: String = "",
        var type: String = "INTEGER",
        var isPrimaryKey: Boolean = false,
        var isAutoIncrement: Boolean = false
    )
    
    var columns by remember { 
        mutableStateOf(listOf(ColumnDef(name = "id", type = "INTEGER", isPrimaryKey = true, isAutoIncrement = true))) 
    }
    
    val sqlTypes = listOf("INTEGER", "TEXT", "REAL", "BLOB", "NUMERIC")
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_create_table)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // 表名输入
                OutlinedTextField(
                    value = tableName,
                    onValueChange = { tableName = it },
                    label = { Text(stringResource(R.string.label_table_name)) },
                    placeholder = { Text(stringResource(R.string.placeholder_table_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                
                Text(
                    text = stringResource(R.string.label_column_definition),
                    style = MaterialTheme.typography.titleSmall
                )
                
                // 字段列表 - 每个字段占据完整宽度,纵向排列属性
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 250.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    columns.forEachIndexed { index, column ->
                        Card(
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // 字段名和删除按钮
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    OutlinedTextField(
                                        value = column.name,
                                        onValueChange = {
                                            columns = columns.toMutableList().apply {
                                                this[index] = column.copy(name = it)
                                            }
                                        },
                                        label = { Text(stringResource(R.string.label_column_name)) },
                                        placeholder = { Text(stringResource(R.string.placeholder_column_name)) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    
                                    if (columns.size > 1) {
                                        IconButton(
                                            onClick = {
                                                columns = columns.toMutableList().apply {
                                                    removeAt(index)
                                                }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = stringResource(R.string.cd_delete_column),
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                                
                                // 长度、类型、主键分两行排列
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    // 字段长度
                                    OutlinedTextField(
                                        value = column.length,
                                        onValueChange = {
                                            columns = columns.toMutableList().apply {
                                                this[index] = column.copy(length = it)
                                            }
                                        },
                                        label = { Text(stringResource(R.string.label_length)) },
                                        placeholder = { Text(stringResource(R.string.placeholder_length)) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    
                                    // 数据类型
                                    var typeExpanded by remember { mutableStateOf(false) }
                                    
                                    ExposedDropdownMenuBox(
                                        expanded = typeExpanded,
                                        onExpandedChange = { typeExpanded = !typeExpanded },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        OutlinedTextField(
                                            value = column.type,
                                            onValueChange = {},
                                            readOnly = true,
                                            label = { Text(stringResource(R.string.label_type)) },
                                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = typeExpanded) },
                                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
                                        )
                                        
                                        ExposedDropdownMenu(
                                            expanded = typeExpanded,
                                            onDismissRequest = { typeExpanded = false }
                                        ) {
                                            sqlTypes.forEach { type ->
                                                DropdownMenuItem(
                                                    text = { Text(type) },
                                                    onClick = {
                                                        columns = columns.toMutableList().apply {
                                                            this[index] = column.copy(type = type)
                                                        }
                                                        typeExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                                
                                // 主键、自增复选框
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Checkbox(
                                            checked = column.isPrimaryKey,
                                            onCheckedChange = { checked ->
                                                columns = columns.toMutableList().apply {
                                                    this[index] = column.copy(
                                                        isPrimaryKey = checked,
                                                        isAutoIncrement = if (!checked) false else column.isAutoIncrement
                                                    )
                                                }
                                            }
                                        )
                                        Text(stringResource(R.string.label_primary_key), style = MaterialTheme.typography.bodyMedium)
                                    }
                                    
                                    // 自增选项：仅 INTEGER 类型 + 主键时显示
                                    if (column.isPrimaryKey && column.type == "INTEGER") {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Checkbox(
                                                checked = column.isAutoIncrement,
                                                onCheckedChange = {
                                                    columns = columns.toMutableList().apply {
                                                        this[index] = column.copy(isAutoIncrement = it)
                                                    }
                                                }
                                            )
                                            Text(stringResource(R.string.label_auto_increment), style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                
                // 添加字段按钮
                OutlinedButton(
                    onClick = {
                        columns = columns + ColumnDef()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.action_add_column))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    // 生成 SQL 列定义
                     val columnDefs = columns.map { col ->
                        val lengthPart = if (col.length.isNotBlank()) "(${col.length})" else ""
                        val pkPart = if (col.isPrimaryKey) " PRIMARY KEY" else ""
                        val autoIncPart = if (col.isAutoIncrement && col.isPrimaryKey && col.type == "INTEGER") " AUTOINCREMENT" else ""
                        "`" + col.name + "` " + col.type + lengthPart + pkPart + autoIncPart
                    }.joinToString(", ")
                    
                    val success = dbClient.createTable(dbName, tableName, columnDefs)
                    if (success) {
                        onSuccess()
                        onDismiss()
                    }
                },
                enabled = tableName.isNotBlank() && columns.all { it.name.isNotBlank() }
            ) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
