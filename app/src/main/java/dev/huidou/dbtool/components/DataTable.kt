package dev.huidou.dbtool.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** 列宽估算时只参考前 N 个字符，避免超长文本把列撑得过宽 */
private const val MAX_COLUMN_REF_CHARS = 40

@Composable
fun DataTable(
    headers: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
    showRowNumber: Boolean = false,
    /** 全局行号偏移：分页时传入当前页之前的总行数，使行号连续（从 1 开始） */
    rowNumberOffset: Int = 0,
    onRowClick: ((Int) -> Unit)? = null,
    onRowLongClick: ((Int) -> Unit)? = null
) {
    val scrollState = rememberScrollState()
    
    // 根据每列最长内容计算固定列宽，保证所有行列对齐；只参考前 MAX_COLUMN_REF_CHARS 个字符
    val columnWidths = remember(headers, rows) {
        headers.indices.map { colIndex ->
            val maxLen = maxOf(
                headers[colIndex].length.coerceAtMost(MAX_COLUMN_REF_CHARS),
                rows.maxOfOrNull { it.getOrNull(colIndex)?.length?.coerceAtMost(MAX_COLUMN_REF_CHARS) ?: 0 } ?: 0
            )
            // 每字符约 8dp，加上 24dp 内边距，最小 60dp（短列不必过宽）
            maxOf((maxLen * 8 + 24).dp, 60.dp)
        }
    }
    // 行号列宽：按最大行号位数估算；未开启行号时为 0
    val rowNumberWidth = remember(showRowNumber, rowNumberOffset, rows.size) {
        if (showRowNumber) {
            val maxNumber = rowNumberOffset + rows.size
            maxOf((maxNumber.toString().length * 8 + 24).dp, 48.dp)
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
}
