package com.mrfeng.kivotoschat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun ComposerActions(expanded: Boolean, onTools: () -> Unit, onFiles: () -> Unit,
    onMemory: () -> Unit, onOutcomes: () -> Unit, showTransfer: Boolean = true) {
    AnimatedVisibility(visible = expanded, enter = expandVertically(expandFrom = Alignment.Top), exit = shrinkVertically(shrinkTowards = Alignment.Top)) {
        Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .5f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ComposerAction("工具与设置", UiGlyph.Tools, Modifier.weight(1f), onClick = onTools)
                if (showTransfer) ComposerAction("跨端文件", UiGlyph.Paperclip, Modifier.weight(1f), onClick = onFiles)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ComposerAction("角色记忆", UiGlyph.Person, Modifier.weight(1f), onClick = onMemory)
                ComposerAction("会话成果", UiGlyph.Folder, Modifier.weight(1f), onClick = onOutcomes)
            }
        }
    }
}

@Composable
private fun ComposerAction(label: String, glyph: UiGlyph, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { AppGlyph(glyph, Modifier.size(19.dp)) }
            }
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                color = if(enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
