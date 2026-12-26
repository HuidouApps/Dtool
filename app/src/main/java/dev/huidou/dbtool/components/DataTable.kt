package dev.huidou.dbtool.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.huidou.dbtool.R

/** 列宽测量时只参考前 N 个字符，避免超长文本把列撑得过宽 */
private const val MAX_COLUMN_REF_CHARS = 40
/** 列宽下限：短列不必过宽 */
private val MIN_COLUMN_WIDTH = 60.dp
private val MIN_ROW_NUMBER_WIDTH = 48.dp
/** 单元格左右内边距合计（左右各 8dp） */
private val CELL_HORIZONTAL_PADDING = 16.dp

/** 按实际字体测量单行文本渲染后的像素宽度；只测量前 MAX_COLUMN_REF_CHARS 个字符，空文本返回 0 */
private fun TextMeasurer.singleLineWidthPx(
    text: String,
    style: TextStyle,
    layoutDirection: LayoutDirection
): Int {
    if (text.isEmpty()) return 0
    return measure(
        text = text.take(MAX_COLUMN_REF_CHARS),
        style = style,
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
        maxLines = 1,
        layoutDirection = layoutDirection
    ).size.width
}

@Composable
fun DataTable(
    headers: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
    showRowNumber: Boolean = false,
    /** 全局行号偏移：分页时传入当前页之前的总行数，使行号连续（从 1 开始） */
    rowNumberOffset: Int = 0,
    /** 当前页码（从 1 开始）：用于详情弹窗标题显示「第几页第几条」 */
    pageNumber: Int = 1,
    onRowClick: ((Int) -> Unit)? = null,
    onRowLongClick: ((Int) -> Unit)? = null
) {
    val scrollState = rememberScrollState()
    // 点击单元格/行号后弹窗展示的整行数据（页码、全局条数序号、行内容）；null 表示未打开
    var inspectedRow by remember { mutableStateOf<Triple<Int, Int, List<String>>?>(null) }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    // 测量用样式与实际渲染的 Text 保持一致，否则测量结果会有偏差
    val cellTextStyle = MaterialTheme.typography.bodySmall
    val headerTextStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)

    // 用实际字体测量每列最宽内容（含表头）来计算固定列宽，保证所有行列对齐；
    // 旧的按字符数估算不区分中英文宽度且忽略系统字体缩放，中文/大写文本会被过窄的列截断成省略号
    val columnWidths = remember(headers, rows, textMeasurer, density, layoutDirection, cellTextStyle, headerTextStyle) {
        val paddingPx = with(density) { CELL_HORIZONTAL_PADDING.roundToPx() }
        headers.indices.map { colIndex ->
            var maxWidthPx = textMeasurer.singleLineWidthPx(headers[colIndex], headerTextStyle, layoutDirection)
            rows.forEach { row ->
                val cellWidthPx = textMeasurer.singleLineWidthPx(
                    row.getOrNull(colIndex).orEmpty(),
                    cellTextStyle,
                    layoutDirection
                )
                if (cellWidthPx > maxWidthPx) maxWidthPx = cellWidthPx
            }
            with(density) { maxOf((maxWidthPx + paddingPx).toDp(), MIN_COLUMN_WIDTH) }
        }
    }
    // 行号列宽：按实际最大行号文本测量；未开启行号时为 0
    val rowNumberWidth = remember(showRowNumber, rowNumberOffset, rows.size, textMeasurer, density, layoutDirection, cellTextStyle) {
        if (showRowNumber) {
            val maxNumberPx = textMeasurer.singleLineWidthPx(
                (rowNumberOffset + rows.size).toString(),
                cellTextStyle,
                layoutDirection
            )
            val paddingPx = with(density) { CELL_HORIZONTAL_PADDING.roundToPx() }
            with(density) { maxOf((maxNumberPx + paddingPx).toDp(), MIN_ROW_NUMBER_WIDTH) }
        } else {
            0.dp
        }
    }
    val totalWidth = columnWidths.fold(rowNumberWidth) { acc, width -> acc + width }
    
    Column(
        modifier = modifier.horizontalScroll(scrollState)
    ) {
        // Table headers
        Row(
            modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer)
        ) {
            if (showRowNumber) {
                Box(
                    modifier = Modifier
                        .width(rowNumberWidth)
                        .border(1.dp, MaterialTheme.colorScheme.outline)
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "#",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            headers.forEachIndexed { index, header ->
                Box(
                    modifier = Modifier
                        .width(columnWidths[index])
                        .border(1.dp, MaterialTheme.colorScheme.outline)
                        .padding(8.dp)
                ) {
                    Text(
                        text = header,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        
        // Table rows：懒加载只组合可见行，避免大表一次性创建大量单元格导致 OOM
        LazyColumn(
            modifier = Modifier
                .width(totalWidth)
                .weight(1f)
        ) {
            itemsIndexed(rows) { rowIndex, row ->
                val rowBgColor = if (rowIndex % 2 == 0) Color.Transparent
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                Row(
                    modifier = Modifier.combinedClickable(
                        onClick = { onRowClick?.invoke(rowIndex) },
                        onLongClick = { onRowLongClick?.invoke(rowIndex) }
                    )
                ) {
                    if (showRowNumber) {
                        Box(
                            modifier = Modifier
                                .width(rowNumberWidth)
                                .border(1.dp, MaterialTheme.colorScheme.outline)
                                .background(rowBgColor)
                                // 行号列单击同样查看整行完整数据
                                .combinedClickable(
                                    onClick = { inspectedRow = Triple(pageNumber, rowNumberOffset + rowIndex + 1, row) },
                                    onLongClick = { onRowLongClick?.invoke(rowIndex) }
                                )
                                .padding(8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = (rowNumberOffset + rowIndex + 1).toString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                    row.forEachIndexed { colIndex, cell ->
                        Box(
                            modifier = Modifier
                                .width(columnWidths[colIndex])
                                .border(1.dp, MaterialTheme.colorScheme.outline)
                                .background(rowBgColor)
                                // 单击单元格/行号查看整行完整数据；长按仍转发给行级长按（编辑/删除等操作）
                                .combinedClickable(
                                    onClick = { inspectedRow = Triple(pageNumber, rowNumberOffset + rowIndex + 1, row) },
                                    onLongClick = { onRowLongClick?.invoke(rowIndex) }
                                )
                                .padding(8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = cell,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    // 整行数据对话框：逐字段展示完整值，可滚动、可选中复制，解决窄列省略号看不全的问题
    inspectedRow?.let { (page, recordNumber, row) ->
        AlertDialog(
            onDismissRequest = { inspectedRow = null },
            title = { Text(stringResource(R.string.label_record_position, page, recordNumber)) },
            text = {
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        headers.forEachIndexed { colIndex, header ->
                            Column {
                                Text(
                                    text = header,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = row.getOrNull(colIndex).orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { inspectedRow = null }) {
                    Text(stringResource(R.string.action_confirm))
                }
            }
        )
    }
}
