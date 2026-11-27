package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class UiGlyph { Back, More, Folder, Paperclip, Smile, Tools, Send, Chevron, Person, Cloud, Screen, Check, ArrowDown, Plus, Close, Search, Advance, Settings, DeleteFloor, Model }

@Composable
internal fun AppGlyph(glyph: UiGlyph, modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier.size(22.dp)) {
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            val stroke = Stroke(1.7f)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
                drawLine(color, Offset(x1, y1), Offset(x2, y2), 1.7f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            fun path(vararg points: Pair<Float, Float>) = drawPath(Path().apply {
                moveTo(points[0].first, points[0].second)
                points.drop(1).forEach { (x, y) -> lineTo(x, y) }
            }, color, style = stroke)
            when (glyph) {
                UiGlyph.DeleteFloor -> { line(4f,6f,20f,6f);line(9f,3f,15f,3f);path(6f to 7f,7f to 21f,17f to 21f,18f to 7f);line(10f,10f,10f,17f);line(14f,10f,14f,17f) }
                UiGlyph.Model -> { drawRoundRect(color,Offset(6f,6f),Size(12f,12f),CornerRadius(2f),style=stroke); for(i in listOf(9f,15f)){line(i,3f,i,6f);line(i,18f,i,21f);line(3f,i,6f,i);line(18f,i,21f,i)} }
                UiGlyph.Settings -> {
                    line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 20f, 18f)
                    listOf(Offset(8f, 6f), Offset(16f, 12f), Offset(10f, 18f)).forEach {
                        drawCircle(color, 2.5f, it)
                    }
                }
                UiGlyph.Advance -> { path(6f to 5f, 15f to 12f, 6f to 19f, 6f to 5f); line(19f, 5f, 19f, 19f) }
                UiGlyph.Plus -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
                UiGlyph.Close -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
                UiGlyph.Search -> { drawCircle(color, 6.5f, Offset(10f, 10f), style = stroke); line(15f, 15f, 21f, 21f) }
                UiGlyph.Back -> { path(12f to 5f, 5f to 12f, 12f to 19f); line(5f, 12f, 20f, 12f) }
                UiGlyph.Chevron -> path(9f to 6f, 15f to 12f, 9f to 18f)
                UiGlyph.ArrowDown -> { line(12f, 4f, 12f, 19f); path(6f to 13f, 12f to 19f, 18f to 13f) }
                UiGlyph.Check -> path(5f to 12f, 10f to 17f, 19f to 7f)
                UiGlyph.More -> listOf(5f, 12f, 19f).forEach { drawCircle(color, 1.6f, Offset(it, 12f)) }
                UiGlyph.Folder -> path(3f to 19f, 3f to 5f, 10f to 5f, 12f to 8f, 21f to 8f, 21f to 19f, 3f to 19f)
                UiGlyph.Paperclip -> drawPath(Path().apply {
                    moveTo(8f, 12f); lineTo(14f, 6f); cubicTo(19f, 1f, 24f, 7f, 19f, 12f)
                    lineTo(11f, 20f); cubicTo(6f, 25f, 0f, 19f, 5f, 14f); lineTo(13f, 6f)
                    moveTo(8f, 16f); cubicTo(6f, 18f, 9f, 20f, 11f, 18f); lineTo(17f, 12f)
                }, color, style = stroke)
                UiGlyph.Smile -> {
                    drawCircle(color, 9f, Offset(12f, 12f), style = stroke)
                    drawCircle(color, 1f, Offset(9f, 10f)); drawCircle(color, 1f, Offset(15f, 10f))
                    drawArc(color, 15f, 150f, false, Offset(8f, 10f), Size(8f, 7f), style = stroke)
                }
                UiGlyph.Tools -> {
                    drawRoundRect(color, Offset(3f, 8f), Size(18f, 12f), CornerRadius(2f), style = stroke)
                    path(8f to 8f, 8f to 4f, 16f to 4f, 16f to 8f)
                    line(3f, 13f, 21f, 13f)
                }
                UiGlyph.Send -> { path(3f to 4f, 21f to 12f, 3f to 20f, 7f to 12f, 3f to 4f); line(7f, 12f, 21f, 12f) }
                UiGlyph.Person -> {
                    drawCircle(color, 3.6f, Offset(12f, 7f), style = stroke)
                    drawArc(color, 180f, 180f, false, Offset(5f, 13f), Size(14f, 12f), style = stroke)
                }
                UiGlyph.Cloud -> drawPath(Path().apply {
                    moveTo(7f, 18f); cubicTo(1f, 18f, 1f, 10f, 7f, 10f)
                    cubicTo(8f, 3f, 17f, 3f, 18f, 10f)
                    cubicTo(24f, 10f, 24f, 18f, 18f, 18f); close()
                }, color, style = stroke)
                UiGlyph.Screen -> {
                    drawRoundRect(color, Offset(3f, 4f), Size(18f, 12f), CornerRadius(2f), style = stroke)
                    line(12f, 16f, 12f, 20f); line(8f, 20f, 16f, 20f)
                }
            }
        }
    }
}

@Composable
internal fun AppIconButton(glyph: UiGlyph, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) {
        AppGlyph(glyph)
    }
}

@Composable
internal fun AppGroup(title: String, rows: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
            Column(content = rows)
        }
    }
}

@Composable
internal fun AppRow(title: String, detail: String = "", enabled: Boolean = true,
                    glyph: UiGlyph? = null, selected: Boolean = false, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) {
        val color = if (enabled || selected) LocalContentColor.current else LocalContentColor.current.copy(alpha = 0.45f)
        CompositionLocalProviderContent(color) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (glyph != null) Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                    Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { AppGlyph(glyph, Modifier.size(20.dp)) }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, color = color.copy(alpha = color.alpha * .8f))
                }
                AppGlyph(if (selected) UiGlyph.Check else UiGlyph.Chevron)
            }
        }
    }
}

@Composable
private fun CompositionLocalProviderContent(color: androidx.compose.ui.graphics.Color, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides color, content = content)
}
