package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** ChatApp owns visibility, animation and keyboard coordination. enabled gates sending. */
@Composable
internal fun StickerTray(
    stickers: List<Sticker>,
    enabled: Boolean = true,
    onManage: () -> Unit,
    onSend: (Sticker) -> Unit
) {
    val outlineColor = MaterialTheme.colorScheme.outline
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
            contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item(key = "manage-stickers") {
                Surface(
                    onClick = onManage,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).aspectRatio(1f)
                        .semantics { contentDescription = "表情库管理" }
                        .drawWithCache {
                            val inset = 1.dp.toPx()
                            val border = Stroke(width = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                            onDrawWithContent {
                                drawContent()
                                drawRoundRect(outlineColor, topLeft = Offset(inset, inset),
                                    size = Size(size.width - inset * 2, size.height - inset * 2),
                                    cornerRadius = CornerRadius(12.dp.toPx()), style = border)
                            }
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        StickerSettingsGlyph()
                    }
                }
            }
            items(stickers, key = { it.id }) { sticker ->
                Surface(
                    onClick = { onSend(sticker) },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).aspectRatio(1f)
                        .semantics { contentDescription = "发送表情：${sticker.label}" },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    StickerLibraryThumbnail(sticker, Modifier.fillMaxSize().alpha(if (enabled) 1f else 0.45f))
                }
            }
            if (stickers.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("还没有表情，点左上角设置添加", Modifier.fillMaxWidth().padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun StickerSettingsGlyph() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            val gear = Path().apply {
                repeat(32) { index ->
                    val angle = index * Math.PI / 16.0
                    val radius = if (index % 4 in 1..2) 10.5 else 8.5
                    val x = (12 + cos(angle) * radius).toFloat()
                    val y = (12 + sin(angle) * radius).toFloat()
                    if (index == 0) moveTo(x, y) else lineTo(x, y)
                }
                close()
            }
            drawPath(gear, color, style = Stroke(1.7f))
            drawCircle(color, radius = 3.3f, center = Offset(12f, 12f), style = Stroke(1.7f))
        }
    }
}
