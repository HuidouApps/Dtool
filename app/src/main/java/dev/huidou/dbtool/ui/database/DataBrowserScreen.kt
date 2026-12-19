package dev.huidou.dbtool.ui.database

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.huidou.dbtool.R
import dev.huidou.dbtool.components.DataTable
import dev.huidou.dbtool.service.DatabaseAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 数据浏览每页行数：大表分页读取，避免一次性加载全部数据导致 OOM */
private const val DATA_PAGE_SIZE = 100

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataBrowserScreen(
    dbName: String,
    tableName: String,
    dbClient: DatabaseAccess,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    // 提前解析字符串资源，避免在协程中用 LocalContext 读取（配置变化时会失效）
    val msgDataAddSuccess = stringResource(R.string.msg_data_add_success)
    val msgDataUpdateSuccess = stringResource(R.string.msg_data_update_success)
    val msgDataDeleted = stringResource(R.string.msg_data_deleted)
    val msgDeleteFailed = stringResource(R.string.msg_delete_failed)
    
    var data by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }
    var columns by remember { mutableStateOf<List<String>>(emptyList()) }
    var columnTypes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }  // 字段名 -> 类型
    var primaryKeyColumns by remember { mutableStateOf<Set<String>>(emptySet()) }  // 主键列集合
    var autoIncrementColumns by remember { mutableStateOf<Set<String>>(emptySet()) }  // 自增列集合
    var showAddDialog by remember { mutableStateOf(false) }
    var editingRow by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var deletingRow by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var selectedRowIndex by remember { mutableStateOf<Int?>(null) }
    var showActionDialog by remember { mutableStateOf(false) }
    var totalRows by remember { mutableStateOf(0L) }
    var currentPage by remember { mutableStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    
    fun loadData(page: Int = currentPage) {
        scope.launch {
            isLoading = true
            // 数据库调用放到 IO 线程：服务为同步 AIDL 实现，避免查询大表阻塞主线程
            val (structure, paged) = withContext(Dispatchers.IO) {
                dbClient.getTableStructure(dbName, tableName) to
                    dbClient.queryDataPaged(
                        dbName = dbName,
                        tableName = tableName,
                        limit = DATA_PAGE_SIZE,
                        offset = page.coerceAtLeast(0) * DATA_PAGE_SIZE
                    )
            }
            columns = structure.map { it["name"] as String }
            // 保存字段类型信息
            columnTypes = structure.associate { 
                (it["name"] as String) to (it["type"] as? String ?: "TEXT")
            }
            // 保存主键列信息（pk > 0 表示是主键）
            primaryKeyColumns = structure.filter { (it["pk"] as? Int ?: 0) > 0 }.map { it["name"] as String }.toSet()
            // 保存自增列信息（autoincrement == true）
            autoIncrementColumns = structure.filter { it["autoincrement"] as? Boolean == true }.map { it["name"] as String }.toSet()
            
            totalRows = paged.total
            val totalPages = if (totalRows <= 0) 1 else ((totalRows + DATA_PAGE_SIZE - 1) / DATA_PAGE_SIZE).toInt()
            var targetPage = page.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
            if (paged.rows.isEmpty() && paged.total > 0L && targetPage > 0) {
                // 当前页数据被删空（如最后一页），回退一页
                targetPage -= 1
            }
            if (targetPage != page) {
                loadData(targetPage)
                return@launch
            }
            currentPage = page
            data = paged.rows
            isLoading = false
        }
    }
    
    LaunchedEffect(Unit) {
        loadData()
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
                        Text(stringResource(R.string.title_data_browser))
                        Text("$dbName > $tableName", style = MaterialTheme.typography.bodySmall)
                    }
                },
                actions = {
                    IconButton(onClick = { loadData() }, enabled = !isLoading) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.cd_refresh))
                    }
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_add_data))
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
            val totalPages = if (totalRows <= 0) 1 else ((totalRows + DATA_PAGE_SIZE - 1) / DATA_PAGE_SIZE).toInt()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_record_count, totalRows),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                if (totalPages > 1) {
                    TextButton(
                        onClick = { loadData(currentPage - 1) },
                        enabled = !isLoading && currentPage > 0
                    ) {
                        Text(stringResource(R.string.action_prev_page))
                    }
                    Text(
                        text = stringResource(R.string.label_page_info, currentPage + 1, totalPages),
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(
                        onClick = { loadData(currentPage + 1) },
                        enabled = !isLoading && currentPage < totalPages - 1
                    ) {
                        Text(stringResource(R.string.action_next_page))
                    }
                }
            }
            
            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(stringResource(R.string.label_loading))
                    }
                }
            } else if (data.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.label_no_data))
                        Text(stringResource(R.string.hint_add_data), style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                DataTable(
                    headers = columns,
                    rows = data.map { row ->
                        columns.map { col ->
                            row[col]?.toString() ?: ""
                        }
                    },
                    onRowLongClick = { index ->
                        selectedRowIndex = index
                        showActionDialog = true
                    },
                    // 表格为懒加载列表，需要占满剩余高度才能纵向滚动
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
    
    // 添加数据对话框
    if (showAddDialog) {
        AddEditDataDialog(
            dbName = dbName,
            tableName = tableName,
            columns = columns,
            columnTypes = columnTypes,
            primaryKeyColumns = primaryKeyColumns,
            autoIncrementColumns = autoIncrementColumns,
            dbClient = dbClient,
            isEdit = false,
            onDismiss = { showAddDialog = false },
            onSuccess = {
                scope.launch {
                    loadData()
                    snackbarHostState.showSnackbar(msgDataAddSuccess)
                }
            }
        )
    }
    
    // 编辑数据对话框
    editingRow?.let { row ->
        AddEditDataDialog(
            dbName = dbName,
            tableName = tableName,
            columns = columns,
            columnTypes = columnTypes,
            primaryKeyColumns = primaryKeyColumns,
            autoIncrementColumns = autoIncrementColumns,
            dbClient = dbClient,
            isEdit = true,
            initialData = row,
            onDismiss = { editingRow = null },
            onSuccess = {
                scope.launch {
                    loadData()
                    snackbarHostState.showSnackbar(msgDataUpdateSuccess)
                }
            }
        )
    }
    
    // 删除确认对话框
    deletingRow?.let { row ->
        AlertDialog(
            onDismissRequest = { deletingRow = null },
            title = { Text(stringResource(R.string.title_confirm_delete)) },
            text = { Text(stringResource(R.string.msg_confirm_delete_record)) },
            confirmButton = {
                OutlinedButton(onClick = { deletingRow = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch {
                        val id = row["id"]
                        if (id != null) {
                            val success = dbClient.deleteData(
                                dbName,
                                tableName,
                                "id = ?",
                                arrayOf(id.toString())
                            )
                            if (success) {
                                loadData()
                                snackbarHostState.showSnackbar(msgDataDeleted)
                            } else {
                                snackbarHostState.showSnackbar(msgDeleteFailed)
                            }
                        }
                    }
                    deletingRow = null
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        )
    }
    
    // 长按操作选择对话框
    if (showActionDialog && selectedRowIndex != null) {
        AlertDialog(
            onDismissRequest = { 
                showActionDialog = false
                selectedRowIndex = null
            },
            title = { Text(stringResource(R.string.title_select_action)) },
            text = { Text(stringResource(R.string.msg_select_record_action)) },
            confirmButton = {
                OutlinedButton(
                    onClick = {
                        showActionDialog = false
                        selectedRowIndex = null
                    }
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            deletingRow = data[selectedRowIndex!!]
                            showActionDialog = false
                            selectedRowIndex = null
                        }
                    ) {
                        Text(stringResource(R.string.action_delete))
                    }
                    Button(
                        onClick = {
                            editingRow = data[selectedRowIndex!!]
                            showActionDialog = false
                            selectedRowIndex = null
                        }
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_edit))
                    }
                }
            }
        )
    }
}

@Composable
fun AddEditDataDialog(
    dbName: String,
    tableName: String,
    columns: List<String>,
    columnTypes: Map<String, String>,  // 字段名 -> 类型
    primaryKeyColumns: Set<String>,  // 主键列集合
    autoIncrementColumns: Set<String>,  // 自增列集合
    dbClient: DatabaseAccess,
    isEdit: Boolean,
    initialData: Map<String, Any?> = emptyMap(),
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    val scope = rememberCoroutineScope()
    
    // 为每个列维护一个状态
    val columnValues = remember(columns, initialData) {
        mutableStateMapOf<String, String>().apply {
            columns.forEach { col ->
                put(col, initialData[col]?.toString() ?: "")
            }
        }
    }
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) stringResource(R.string.title_edit_data) else stringResource(R.string.title_add_data)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                columns.filter { col ->
                    // 编辑模式：所有列都显示
                    // 添加模式：仅跳过自增列（AUTOINCREMENT），主键但非自增的列仍需用户手动输入
                    if (isEdit) {
                        true
                    } else {
                        !autoIncrementColumns.contains(col)
                    }
                }.forEach { col ->
                    val isPrimaryKey = primaryKeyColumns.contains(col)
                    OutlinedTextField(
                        value = columnValues[col] ?: "",
                        onValueChange = { columnValues[col] = it },
                        label = { Text(col) },
                        singleLine = true,
                        enabled = !(isEdit && isPrimaryKey),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val values = mutableMapOf<String, Any?>()
                    columns.filter { col ->
                        // 添加模式时仅跳过自增列
                        if (!isEdit) {
                            !autoIncrementColumns.contains(col)
                        } else {
                            true
                        }
                    }.forEach { col ->
                        val value = columnValues[col]
                        // 编辑模式只提交改动过的列：未改动的超长文本/BLOB 展示时已被截断，不能写回数据库
                        if (isEdit && value == (initialData[col]?.toString() ?: "")) return@forEach
                        if (!value.isNullOrBlank()) {
                            val columnType = columnTypes[col]?.uppercase() ?: "TEXT"
                            values[col] = when {
                                columnType.contains("TEXT") || columnType.contains("CHAR") || columnType.contains("CLOB") -> value
                                columnType.contains("INTEGER") || columnType.contains("INT") -> value.toLongOrNull() ?: value
                                columnType.contains("REAL") || columnType.contains("FLOAT") || columnType.contains("DOUBLE") || columnType.contains("NUMERIC") -> value.toDoubleOrNull() ?: value
                                columnType.contains("BLOB") -> value
                                else -> value
                            }
                        } else {
                            values[col] = null
                        }
                    }
                    
                    if (values.isEmpty()) {
                        // 未做任何修改
                        onDismiss()
                    } else if (isEdit) {
                        val id = initialData["id"]
                        if (id != null) {
                            scope.launch {
                                val result = dbClient.updateData(
                                    dbName,
                                    tableName,
                                    values,
                                    "id = ?",
                                    arrayOf(id.toString())
                                )
                                if (result) {
                                    onSuccess()
                                    onDismiss()
                                }
                            }
                        }
                    } else {
                        scope.launch {
                            val result = dbClient.insertData(dbName, tableName, values)
                            if (result) {
                                onSuccess()
                                onDismiss()
                            }
                        }
                    }
                },
                enabled = columns.any { col -> !(columnValues[col].isNullOrEmpty()) }
            ) {
                Text(if (isEdit) stringResource(R.string.action_update) else stringResource(R.string.action_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
