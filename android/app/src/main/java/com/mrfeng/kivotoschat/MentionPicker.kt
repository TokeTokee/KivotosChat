package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class MentionQuery(val start: Int, val end: Int, val query: String)

/** Only the token immediately before the caret is a candidate; email addresses remain plain text. */
internal fun activeMention(value: TextFieldValue): MentionQuery? {
    if (!value.selection.collapsed) return null
    val end = value.selection.end.coerceIn(0, value.text.length)
    val start = value.text.lastIndexOf('@', (end - 1).coerceAtLeast(0))
    if (start < 0 || start >= end) return null
    if (start > 0 && (value.text[start - 1] in 'a'..'z' || value.text[start - 1] in 'A'..'Z' || value.text[start - 1] in '0'..'9' || value.text[start - 1] in "_@.+-")) return null
    val query = value.text.substring(start + 1, end)
    if (query.length > 80 || query.any { it.isWhitespace() || it in "@，。！？,!?;；:：" }) return null
    return MentionQuery(start, end, query)
}

internal fun mentionMembers(c: Conversation): List<GroupMember> = (
    c.members + c.sceneCast + c.interaction.actors.map { GroupMember(it.id,it.name,it.persona,it.avatarId) }
).distinctBy { it.id }
internal fun filterMentionMembers(members: List<GroupMember>, query: String) =
    members.filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }

internal fun insertMention(value: TextFieldValue, member: GroupMember, query: MentionQuery?): TextFieldValue {
    val start = query?.start ?: minOf(value.selection.start, value.selection.end)
    val end = query?.end ?: maxOf(value.selection.start, value.selection.end)
    val prefix = if (query == null && start > 0 && !value.text[start - 1].isWhitespace()) " " else ""
    val token = prefix + "@" + member.name + " "
    val text = value.text.replaceRange(start, end, token)
    return TextFieldValue(text, TextRange(start + token.length))
}

@Composable
internal fun MentionPicker(members: List<GroupMember>, query: String, onPick: (GroupMember) -> Unit, onClose: () -> Unit) {
    val state = rememberLazyListState()
    LaunchedEffect(query) { state.scrollToItem(0) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start=16.dp,end=4.dp), verticalAlignment=Alignment.CenterVertically) {
                Text(if(query.isBlank())"选择要提及的成员" else "匹配成员 · ${members.size}", Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant)
                AppIconButton(UiGlyph.Close,"关闭成员列表",onClick=onClose)
            }
            LazyColumn(state=state,modifier=Modifier.fillMaxWidth().heightIn(max=188.dp).semantics{contentDescription="提及成员列表"}) {
                items(members,key={it.id}) { member ->
                    Surface(onClick={onPick(member)},color=MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(Modifier.fillMaxWidth().heightIn(min=56.dp).padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            RoleAvatar(member.name,member.avatarId,Modifier.size(36.dp).semantics{contentDescription="${member.name}的头像"})
                            Text(member.name,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text("@",color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
