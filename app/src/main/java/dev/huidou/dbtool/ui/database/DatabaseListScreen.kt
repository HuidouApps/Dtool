package dev.huidou.dbtool.ui.database

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.huidou.db.util.DatabaseFiles
import dev.huidou.dbtool.R
import dev.huidou.dbtool.provider.UniversalDatabaseClient
import dev.huidou.dbtool.service.DatabaseAccess
import dev.huidou.dbtool.service.DatabaseFileImporter
import dev.huidou.dbtool.service.DatabaseSource
import dev.huidou.dbtool.service.FileImportAnalysis
import dev.huidou.dbtool.service.ImportProgress
import dev.huidou.dbtool.service.LegacyDatabaseClient
import dev.huidou.dbtool.service.LegacyDatabaseImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatabaseListScreen(
    dbClient: DatabaseAccess,
    localClient: UniversalDatabaseClient,
    legacyClient: LegacyDatabaseClient,
    legacyInstalled: Boolean,
    dataSource: DatabaseSource,
    onDataSourceChange: (DatabaseSource) -> Unit,
    onDatabaseSelected: (String) -> Unit,
    onMenuClick: () -> Unit = {}
) {
    val context = LocalContext.current
    // 提前解析字符串资源，避免在协程中用 LocalContext 读取（配置变化时会失效）
    val resources = LocalResources.current
    val msgDatabaseCreated = stringResource(R.string.msg_database_created)
    val msgDatabaseCreateFailed = stringResource(R.string.msg_database_create_failed)
    val msgDatabaseDeleted = stringResource(R.string.msg_database_deleted)
    val msgDeleteFailed = stringResource(R.string.msg_delete_failed)
    val msgLegacyNotInstalled = stringResource(R.string.msg_legacy_not_installed)
    val msgLegacyConnectFailed = stringResource(R.string.msg_legacy_connect_failed)
    val msgLegacyNoDatabase = stringResource(R.string.msg_legacy_no_database)
    val msgFilePickerUnavailable = stringResource(R.string.msg_file_picker_unavailable)
    Log.d("DatabaseListScreen", "=== DatabaseListScreen Composable entered ===")
    
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    
    var databases by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var isServiceConnected by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var databaseToDelete by remember { mutableStateOf<String?>(null) }
    var selectedDatabaseIndex by remember { mutableStateOf<Int?>(null) }
    var showActionDialog by remember { mutableStateOf(false) }
    var retryCount by remember { mutableStateOf(0) }
    var sourceMenuExpanded by remember { mutableStateOf(false) }

    // ==================== 旧版导入状态 ====================
    // legacyClient / legacyInstalled 由上层统一持有，这里只管理导入交互
    var showLegacyDialog by remember { mutableStateOf(false) }
    var legacyLoading by remember { mutableStateOf(false) }
    var legacyDatabases by remember { mutableStateOf<List<String>>(emptyList()) }
    val selectedLegacyDatabases = remember { mutableStateListOf<String>() }
    var isImporting by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf<ImportProgress?>(null) }

    // ==================== 数据库文件导入状态 ====================
    var fileImportingName by remember { mutableStateOf<String?>(null) }
    var pendingFileImport by remember { mutableStateOf<FileImportAnalysis?>(null) }

    // ==================== 批量管理模式状态 ====================
    var isBatchMode by remember { mutableStateOf(false) }
    val selectedNames = remember { mutableStateListOf<String>() }
    var batchMenuExpanded by remember { mutableStateOf(false) }
    var showBatchDeleteDialog by remember { mutableStateOf(false) }
    var showBatchRenameDialog by remember { mutableStateOf(false) }
    val renameTexts = remember { mutableStateMapOf<String, String>() } // oldName -> newName
    
    fun loadDatabases(showLoading: Boolean = true) {
        scope.launch {
            if (showLoading) isLoading = true
            
            // 检查服务连接状态
            isServiceConnected = dbClient.isServiceConnected()
            
            if (!isServiceConnected) {
                // 等待服务连接，最多重试5次
                var retries = 0
                while (!dbClient.isServiceConnected() && retries < 5) {
                    delay(500) // 每次等待500ms
                    retries++
                    isServiceConnected = dbClient.isServiceConnected()
                }
            }
            
            databases = dbClient.getDatabases()
            isLoading = false
            
            if (databases.isEmpty() && retryCount < 3) {
                // 如果为空且重试次数少于3次，自动重试
                retryCount++
                delay(1000)
                loadDatabases(false)
            } else {
                retryCount = 0
            }
        }
    }

    // ==================== 旧版导入 ====================

    fun openLegacyImport() {
        if (!legacyInstalled) {
            Toast.makeText(context, msgLegacyNotInstalled, Toast.LENGTH_SHORT).show()
            return
        }
        selectedLegacyDatabases.clear()
        legacyDatabases = emptyList()
        legacyLoading = true
        showLegacyDialog = true
        scope.launch {
            val connected = legacyClient.connect()
            if (!connected) {
                legacyLoading = false
                showLegacyDialog = false
                Toast.makeText(context, msgLegacyConnectFailed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            legacyDatabases = legacyClient.getDatabaseNames()
            legacyLoading = false
            if (legacyDatabases.isEmpty()) {
                showLegacyDialog = false
                Toast.makeText(context, msgLegacyNoDatabase, Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun startLegacyImport() {
        val targets = selectedLegacyDatabases.toList()
        if (targets.isEmpty()) return
        showLegacyDialog = false
        isImporting = true
        importProgress = null
        scope.launch {
            val summary = try {
                LegacyDatabaseImporter.importDatabases(legacyClient, localClient, targets) { progress ->
                    scope.launch { importProgress = progress }
                }
            } catch (e: Exception) {
                Log.e("DatabaseListScreen", "Legacy import failed", e)
                null
            }
            isImporting = false
            importProgress = null
            if (summary == null) {
                Toast.makeText(context, msgLegacyConnectFailed, Toast.LENGTH_SHORT).show()
            } else {
                loadDatabases()
                Toast.makeText(
                    context,
                    resources.getString(
                        R.string.msg_import_result,
                        summary.importedCount,
                        summary.totalRows,
                        summary.skippedCount,
                        summary.failedCount
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // ==================== 数据库文件导入 ====================

    fun runFileImport(analysis: FileImportAnalysis, overwrite: Boolean) {
        val firstTarget = analysis.candidates.firstOrNull()?.targetName.orEmpty()
        fileImportingName = firstTarget
        scope.launch {
            val result = DatabaseFileImporter.import(context, analysis.candidates, overwrite)
            fileImportingName = null
            loadDatabases(showLoading = false)
            val failed = result.failed + analysis.invalidNames.size + analysis.orphanSidecars.size
            val message = if (failed > 0) {
                resources.getString(
                    R.string.msg_import_file_result,
                    result.importedDatabases,
                    result.importedSidecars,
                    failed
                )
            } else {
                resources.getString(
                    R.string.msg_import_file_success,
                    result.importedDatabases,
                    result.importedSidecars
                )
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun handlePickedFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val analysis = withContext(Dispatchers.IO) {
                DatabaseFileImporter.analyze(
                    context.contentResolver,
                    uris,
                    DatabaseFiles.databaseDirectory(context)
                )
            }
            if (analysis.candidates.isEmpty()) {
                val message = when {
                    analysis.invalidNames.isNotEmpty() ->
                        resources.getString(R.string.msg_import_file_invalid, analysis.invalidNames.first())
                    analysis.orphanSidecars.isNotEmpty() ->
                        resources.getString(R.string.msg_import_file_orphan, analysis.orphanSidecars.first())
                    else -> resources.getString(R.string.msg_import_file_no_valid)
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (analysis.conflicts.isNotEmpty()) {
                pendingFileImport = analysis
            } else {
                runFileImport(analysis, overwrite = false)
            }
        }
    }

    val fileImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        handlePickedFiles(uris)
    }

    fun startFileImport() {
        if (dataSource != DatabaseSource.LOCAL) return
        try {
            fileImportLauncher.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            Log.e("DatabaseListScreen", "No document picker available", e)
            Toast.makeText(context, msgFilePickerUnavailable, Toast.LENGTH_SHORT).show()
        }
    }

    // 数据源由上层切换，旧版连接的生命周期也由上层管理，此处不再主动解绑

    // ==================== 批量管理模式辅助函数 ====================

    fun toggleSelection(name: String) {
        if (name in selectedNames) selectedNames.remove(name) else selectedNames.add(name)
    }

    fun enterBatchMode() {
        isBatchMode = true
        selectedNames.clear()
    }

    fun exitBatchMode() {
        isBatchMode = false
        selectedNames.clear()
        batchMenuExpanded = false
    }

    fun isRenameValid(): Boolean {
        if (renameTexts.isEmpty()) return false
        val allNames = databases.map { it["name"] as String }
        val newNames = renameTexts.values.map { it.trim() }
        if (newNames.any { it.isBlank() }) return false
        if (newNames.any { it.contains('/') || it.contains('\\') }) return false
        if (newNames.any { !DatabaseFiles.isDatabaseFileName(it) }) return false
        if (newNames.toSet().size != newNames.size) return false
        renameTexts.forEach { (old, new) ->
            val t = new.trim()
            if (t != old && allNames.contains(t)) return false
        }
        return true
    }

    // 切换数据源后重新加载列表（同时退出批量模式，避免选中项跨数据源残留）
    LaunchedEffect(dataSource) {
        exitBatchMode()
        retryCount = 0
        loadDatabases()
    }

    // 批量管理模式下按返回键仅退出批量管理，不交给系统退出应用
    BackHandler(enabled = isBatchMode) {
        exitBatchMode()
    }
    
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    if (isBatchMode) {
                        Text(stringResource(R.string.label_selected_count, selectedNames.size))
                    } else {
                        Column {
                            Text(
                                stringResource(R.string.title_database_management),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isLoading) stringResource(R.string.label_loading) else stringResource(R.string.label_database_count, databases.size),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (isBatchMode) {
                        IconButton(onClick = { exitBatchMode() }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_exit_batch_mode)
                            )
                        }
                    } else {
                        IconButton(onClick = onMenuClick) {
                            Icon(
                                painter = painterResource(R.drawable.ic_list),
                                contentDescription = stringResource(R.string.cd_open_settings)
                            )
                        }
                    }
                },
                actions = {
                    if (isBatchMode) {
                        val allSelected = databases.isNotEmpty() && selectedNames.size == databases.size
                        TextButton(onClick = {
                            if (allSelected) {
                                selectedNames.clear()
                            } else {
                                selectedNames.clear()
                                selectedNames.addAll(databases.map { it["name"] as String })
                            }
                        }) {
                            Text(stringResource(if (allSelected) R.string.action_deselect_all else R.string.action_select_all))
                        }
                        Box {
                            IconButton(
                                onClick = { batchMenuExpanded = true },
                                enabled = selectedNames.isNotEmpty()
                            ) {
                                Icon(
                                    Icons.Filled.MoreVert,
                                    contentDescription = stringResource(R.string.cd_batch_actions)
                                )
                            }
                            DropdownMenu(
                                expanded = batchMenuExpanded,
                                onDismissRequest = { batchMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_batch_delete)) },
                                    onClick = {
                                        batchMenuExpanded = false
                                        showBatchDeleteDialog = true
                                    },
                                    enabled = selectedNames.isNotEmpty()
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_batch_rename)) },
                                    onClick = {
                                        batchMenuExpanded = false
                                        renameTexts.clear()
                                        selectedNames.forEach { renameTexts[it] = it }
                                        showBatchRenameDialog = true
                                    },
                                    enabled = selectedNames.isNotEmpty()
                                )
                            }
                        }
                    } else {
                        // 数据源切换：单图标菜单，不占标题宽度
                        Box {
                            IconButton(onClick = { sourceMenuExpanded = true }) {
                                Icon(
                                    Icons.Default.Storage,
                                    contentDescription = stringResource(R.string.cd_data_source)
                                )
                            }
                            DropdownMenu(
                                expanded = sourceMenuExpanded,
                                onDismissRequest = { sourceMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.data_source_local)) },
                                    trailingIcon = {
                                        if (dataSource == DatabaseSource.LOCAL) Icon(Icons.Default.Check, contentDescription = null)
                                    },
                                    onClick = {
                                        sourceMenuExpanded = false
                                        onDataSourceChange(DatabaseSource.LOCAL)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.data_source_legacy)) },
                                    enabled = legacyInstalled,
                                    trailingIcon = {
                                        if (dataSource == DatabaseSource.LEGACY) Icon(Icons.Default.Check, contentDescription = null)
                                    },
                                    onClick = {
                                        sourceMenuExpanded = false
                                        onDataSourceChange(DatabaseSource.LEGACY)
                                    }
                                )
                                // 导入为低频动作，收进数据源菜单（仅本应用数据源可用）
                                if (dataSource == DatabaseSource.LOCAL) {
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.action_import_database_file)) },
                                        leadingIcon = { Icon(Icons.Default.FileOpen, contentDescription = null) },
                                        onClick = {
                                            sourceMenuExpanded = false
                                            startFileImport()
                                        }
                                    )
                                    if (legacyInstalled) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.title_import_legacy)) },
                                            leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                                            onClick = {
                                                sourceMenuExpanded = false
                                                openLegacyImport()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        IconButton(
                            onClick = { enterBatchMode() },
                            enabled = databases.isNotEmpty()
                        ) {
                            Icon(
                                Icons.Filled.Checklist,
                                contentDescription = stringResource(R.string.cd_batch_mode)
                            )
                        }
                        IconButton(
                            onClick = { loadDatabases() },
                            enabled = !isLoading
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.cd_refresh),
                                modifier = if (isLoading) Modifier else Modifier
                            )
                        }
                        IconButton(onClick = { showCreateDialog = true }) {
                            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.cd_create_database))
                        }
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
                // 加载状态
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(stringResource(R.string.label_loading_database_list))
                        if (!isServiceConnected) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.label_waiting_service),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            } else if (databases.isEmpty()) {
                // 空状态
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Default.Storage,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(stringResource(R.string.label_no_database))
                        Text(stringResource(R.string.hint_create_database), style = MaterialTheme.typography.bodySmall)
                        
                        // 刷新 / 导入按钮
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = { loadDatabases() }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.action_refresh))
                            }
                            if (dataSource == DatabaseSource.LOCAL) {
                                OutlinedButton(onClick = { startFileImport() }) {
                                    Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.action_import_database_file))
                                }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(databases) { index, db ->
                        val dbName = db["name"] as String
                        val dbSize = db["size"] as Long
                        val lastModified = db["last_modified"] as Long
                        val isSelected = dbName in selectedNames

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(CardDefaults.shape)
                                .combinedClickable(
                                    onClick = {
                                        if (isBatchMode) toggleSelection(dbName) else onDatabaseSelected(dbName)
                                    },
                                    onLongClick = {
                                        if (!isBatchMode) {
                                            selectedDatabaseIndex = index
                                            showActionDialog = true
                                        }
                                    }
                                ),
                            colors = if (isBatchMode && isSelected) {
                                CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                            } else {
                                CardDefaults.cardColors()
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = if (isBatchMode) Arrangement.spacedBy(12.dp) else Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isBatchMode) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = { toggleSelection(dbName) }
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = dbName,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    // 旧版数据源不提供单库大小与修改时间，统一显示占位符
                                    val legacySource = dataSource == DatabaseSource.LEGACY
                                    Text(
                                        text = stringResource(
                                            R.string.label_db_size_and_date,
                                            if (legacySource) stringResource(R.string.label_db_size_unknown) else formatFileSize(dbSize),
                                            if (legacySource) stringResource(R.string.label_db_size_unknown) else formatDate(lastModified)
                                        ),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    
    // 创建数据库对话框
    if (showCreateDialog) {
        CreateDatabaseDialog(
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                scope.launch {
                    val success = dbClient.createDatabase(name)
                    if (success) {
                        loadDatabases()
                        snackbarHostState.showSnackbar(msgDatabaseCreated)
                    } else {
                        snackbarHostState.showSnackbar(msgDatabaseCreateFailed)
                    }
                }
                showCreateDialog = false
            }
        )
    }
    
    // 删除确认对话框
    databaseToDelete?.let { dbName ->
        AlertDialog(
            onDismissRequest = { databaseToDelete = null },
            title = { Text(stringResource(R.string.title_confirm_delete)) },
            text = { Text(stringResource(R.string.msg_confirm_delete_database, dbName)) },
            confirmButton = {
                OutlinedButton(onClick = { databaseToDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch {
                        val success = dbClient.deleteDatabase(dbName)
                        if (success) {
                            loadDatabases()
                            snackbarHostState.showSnackbar(msgDatabaseDeleted)
                        } else {
                            snackbarHostState.showSnackbar(msgDeleteFailed)
                        }
                    }
                    databaseToDelete = null
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        )
    }
    
    // 批量删除确认对话框
    if (showBatchDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteDialog = false },
            title = { Text(stringResource(R.string.title_batch_delete)) },
            text = { Text(stringResource(R.string.msg_confirm_batch_delete, selectedNames.size)) },
            confirmButton = {
                OutlinedButton(onClick = { showBatchDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showBatchDeleteDialog = false
                    val toDelete = selectedNames.toList()
                    scope.launch {
                        var ok = 0
                        var fail = 0
                        toDelete.forEach { if (dbClient.deleteDatabase(it)) ok++ else fail++ }
                        snackbarHostState.showSnackbar(resources.getString(R.string.msg_batch_delete_result, ok, fail))
                        loadDatabases()
                        exitBatchMode()
                    }
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        )
    }

    // 批量重命名对话框
    if (showBatchRenameDialog) {
        AlertDialog(
            onDismissRequest = { showBatchRenameDialog = false },
            title = { Text(stringResource(R.string.title_batch_rename)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    selectedNames.forEach { oldName ->
                        Text(
                            text = oldName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = renameTexts[oldName] ?: oldName,
                            onValueChange = { renameTexts[oldName] = it },
                            label = { Text(stringResource(R.string.label_new_database_name)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBatchRenameDialog = false
                        val renames = renameTexts.map { it.key to it.value.trim() }
                        scope.launch {
                            var ok = 0
                            var fail = 0
                            renames.forEach { (old, new) ->
                                if (new == old) ok++
                                else if (dbClient.renameDatabase(old, new)) ok++ else fail++
                            }
                            snackbarHostState.showSnackbar(resources.getString(R.string.msg_batch_rename_result, ok, fail))
                            loadDatabases()
                            exitBatchMode()
                        }
                    },
                    enabled = isRenameValid()
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchRenameDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // 长按操作选择对话框
    if (showActionDialog && selectedDatabaseIndex != null) {
        AlertDialog(
            onDismissRequest = { 
                showActionDialog = false
                selectedDatabaseIndex = null
            },
            title = { Text(stringResource(R.string.title_select_action)) },
            text = { Text(stringResource(R.string.msg_select_database_action)) },
            confirmButton = {
                OutlinedButton(
                    onClick = {
                        showActionDialog = false
                        selectedDatabaseIndex = null
                    }
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        databaseToDelete = databases[selectedDatabaseIndex!!]["name"] as String
                        showActionDialog = false
                        selectedDatabaseIndex = null
                    }
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            }
        )
    }

    // 数据库文件覆盖确认对话框
    pendingFileImport?.let { analysis ->
        AlertDialog(
            onDismissRequest = { pendingFileImport = null },
            title = { Text(stringResource(R.string.title_import_file_conflict)) },
            text = {
                Text(
                    stringResource(
                        R.string.msg_import_file_conflict,
                        analysis.conflicts.joinToString("\n")
                    )
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingFileImport = null
                    runFileImport(analysis, overwrite = true)
                }) {
                    Text(stringResource(R.string.action_overwrite))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingFileImport = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // 数据库文件导入进度对话框（不可取消）
    fileImportingName?.let { name ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text(stringResource(R.string.title_importing)) },
            text = {
                Column {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(stringResource(R.string.msg_importing_file, name))
                }
            },
            confirmButton = { }
        )
    }

    // 旧版数据库选择对话框
    if (showLegacyDialog) {
        AlertDialog(
            onDismissRequest = { showLegacyDialog = false },
            title = { Text(stringResource(R.string.title_import_legacy)) },
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.label_import_legacy_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    if (legacyLoading) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.label_loading))
                        }
                    } else {
                        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                            items(legacyDatabases) { dbName ->
                                val checked = dbName in selectedLegacyDatabases
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (checked) selectedLegacyDatabases.remove(dbName)
                                            else selectedLegacyDatabases.add(dbName)
                                        },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            if (isChecked) selectedLegacyDatabases.add(dbName)
                                            else selectedLegacyDatabases.remove(dbName)
                                        }
                                    )
                                    Text(dbName, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { startLegacyImport() },
                    enabled = !legacyLoading && selectedLegacyDatabases.isNotEmpty()
                ) {
                    Text(stringResource(R.string.action_import))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLegacyDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // 导入进度对话框（不可取消）
    if (isImporting) {
        val progress = importProgress
        AlertDialog(
            onDismissRequest = { },
            title = { Text(stringResource(R.string.title_importing)) },
            text = {
                Column {
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.databaseIndex.toFloat() / progress.databaseTotal },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(
                                R.string.msg_import_progress,
                                progress.databaseName,
                                progress.databaseIndex,
                                progress.databaseTotal
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.label_import_current_table, progress.tableName),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(stringResource(R.string.label_loading))
                    }
                }
            },
            confirmButton = { }
        )
    }
}

@Composable
fun CreateDatabaseDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var dbName by remember { mutableStateOf("") }
    
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_create_database)) },
        text = {
            OutlinedTextField(
                value = dbName,
                onValueChange = { dbName = it },
                label = { Text(stringResource(R.string.label_database_name)) },
                placeholder = { Text(stringResource(R.string.placeholder_database_name)) },
                singleLine = true
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dbName) },
                enabled = dbName.isNotBlank()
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

private fun formatFileSize(size: Long): String {
    return when {
        size < 1024 -> "$size B"
        size < 1024 * 1024 -> "${size / 1024} KB"
        else -> String.format("%.2f MB", size / (1024.0 * 1024.0))
    }
}

private fun formatDate(timestamp: Long): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
    return sdf.format(Date(timestamp))
}
