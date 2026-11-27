package com.mrfeng.kivotoschat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val directoryFilters = linkedMapOf(1 to "未读", 2 to "群聊", 4 to "草稿", 8 to "归档")

@Composable
internal fun DirectoryFilterDialog(mask: Int, contacts: Boolean, change: (Int) -> Unit, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (contacts) "筛选通讯录" else "筛选消息") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("所选条件须同时满足（AND）。全部表示没有筛选条件，包含已归档会话。",
                    style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .clickable(role = Role.RadioButton, onClick = { change(0) }),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mask == 0, onClick = null)
                    Text("全部", Modifier.padding(start = 12.dp))
                }
                directoryFilters.filterKeys { !contacts || it != 2 }.forEach { (bit, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = mask and bit != 0, role = Role.Checkbox,
                            onValueChange = { change(mask xor bit) }),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = mask and bit != 0, onCheckedChange = null)
                        Text(label, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("完成") } },
        dismissButton = { TextButton(onClick = { change(0) }) { Text("清空条件") } }
    )
}

@Composable
internal fun DirectoryFilterBanner(
    mask: Int, collapsed: Boolean, collapse: (Boolean) -> Unit, remove: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (mask == 0) return
    Surface(modifier.widthIn(max = 220.dp), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer, shadowElevation = 6.dp) {
        Column {
            TextButton(onClick = { collapse(!collapsed) }, modifier = Modifier.heightIn(min = 48.dp)
                .semantics { contentDescription = if (collapsed) "展开筛选条件" else "收起筛选条件" }) {
                Text("筛选 ${directoryFilters.keys.count { mask and it != 0 }} · ${if (collapsed) "展开" else "收起"}")
            }
            if (!collapsed) Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                directoryFilters.forEach { (bit, label) ->
                    if (mask and bit != 0) Row(Modifier.fillMaxWidth().padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { remove(bit) }, modifier = Modifier.size(48.dp)
                            .semantics { contentDescription = "移除${label}筛选" }) { Text("×") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DirectorySearchField(query: String, contacts: Boolean, change: (String) -> Unit) {
    val hint = if (contacts) "搜索角色或消息" else "搜索会话或消息"
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
        BasicTextField(value = query, onValueChange = change, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { contentDescription = hint },
            decorationBox = { inner ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        if (query.isEmpty()) Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge)
                        inner()
                    }
                    if (query.isNotEmpty()) TextButton(onClick = { change("") },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("清空") }
                    else Spacer(Modifier.width(14.dp))
                }
            })
    }
}

/** A horizontal drag consumes the gesture; action buttons live behind the translated card. */
@Composable
internal fun DirectorySwipeRow(
    enabled: Boolean, expanded: Boolean, setExpanded: (Boolean) -> Unit,
    pinned: Boolean, pin: () -> Unit, hide: () -> Unit, read: () -> Unit,
    content: @Composable (Modifier) -> Unit
) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val actionWidth = minOf(maxWidth * .78f, 252.dp)
        val extent = with(density) { actionWidth.toPx() }
        var dragOffset by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        val offset by animateFloatAsState(
            targetValue = if (!enabled) 0f else if (dragging) dragOffset else if (expanded) extent else 0f,
            animationSpec = if (dragging) snap() else tween(durationMillis = 180),
            label = "directory-swipe"
        )
        val dragState = rememberDraggableState { delta -> dragOffset = (dragOffset - delta).coerceIn(0f, extent) }
        LaunchedEffect(enabled) { if (!enabled) { dragging = false; setExpanded(false) } }
        if (enabled && offset > 0f) Box(Modifier.matchParentSize(), contentAlignment = AbsoluteAlignment.TopRight) {
        Row(Modifier.width(actionWidth).fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically) {
            val colors = MaterialTheme.colorScheme
            DirectorySwipeAction(if (pinned) "取消置顶" else "置顶", colors.primary,
                Modifier.weight(1f)) { setExpanded(false); pin() }
            DirectorySwipeAction("删除", colors.error, Modifier.weight(1f),
                "删除消息卡片，保留角色与聊天记录") { setExpanded(false); hide() }
            DirectorySwipeAction("标为已读", colors.tertiary, Modifier.weight(1f)) {
                setExpanded(false); read()
            }
        }
        }
        content(Modifier.absoluteOffset { IntOffset(-offset.roundToInt(), 0) }
            .draggable(state = dragState, orientation = Orientation.Horizontal, enabled = enabled, reverseDirection = false,
                onDragStarted = { dragOffset = offset; dragging = true },
                onDragStopped = { velocity ->
                    val reveal = when {
                        velocity < -600f -> true
                        velocity > 600f -> false
                        else -> dragOffset > extent * .4f
                    }
                    setExpanded(reveal)
                    dragging = false
                }))
    }
}

@Composable
private fun DirectorySwipeAction(
    label: String, color: Color, modifier: Modifier, description: String = label, action: () -> Unit
) {
    Box(modifier.fillMaxHeight().heightIn(min = 48.dp).background(color)
        .clickable(role = Role.Button, onClickLabel = description, onClick = action)
        .semantics { contentDescription = description }.padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = contentColorFor(color), style = MaterialTheme.typography.labelLarge)
    }
}
