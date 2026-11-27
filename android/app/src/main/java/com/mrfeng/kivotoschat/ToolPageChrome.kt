package com.mrfeng.kivotoschat

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A child panel can consume the dialog's back action before its containing page closes. */
internal class ToolPageBackStack {
    private val handlers = linkedMapOf<Any, () -> Boolean>()
    fun register(key: Any, handler: () -> Boolean) { handlers[key] = handler }
    fun remove(key: Any) { handlers.remove(key) }
    fun consume(): Boolean = handlers.values.toList().asReversed().any { it() }
}
internal val LocalToolPageBackStack = staticCompositionLocalOf<ToolPageBackStack?> { null }

@Composable
internal fun ToolPageBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val stack = LocalToolPageBackStack.current
    val currentEnabled by rememberUpdatedState(enabled)
    val currentBack by rememberUpdatedState(onBack)
    val key = remember { Any() }
    DisposableEffect(stack, key) {
        stack?.register(key) { if (currentEnabled) { currentBack(); true } else false }
        onDispose { stack?.remove(key) }
    }
}

@Composable
internal fun ToolSection(title: String, subtitle: String = "", content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
internal fun ToolExplanation(title: String = "使用说明", content: @Composable ColumnScope.() -> Unit) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(title) { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Surface(onClick = { expanded = !expanded }, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AppGlyph(if (expanded) UiGlyph.ArrowDown else UiGlyph.Chevron)
                }
            }
            if (expanded) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable internal fun ToolToggle(label:String,checked:Boolean,onChange:(Boolean)->Unit,enabled:Boolean=true,checkbox:Boolean=false){
    val role=if(checkbox)androidx.compose.ui.semantics.Role.Checkbox else androidx.compose.ui.semantics.Role.Switch
    Row(Modifier.fillMaxWidth().toggleable(checked,enabled=enabled,role=role,onValueChange=onChange).padding(vertical=6.dp),
        horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
        if(checkbox)Checkbox(checked,null,enabled=enabled)else Switch(checked,null,enabled=enabled)
        Text(label,Modifier.weight(1f))
    }
}
