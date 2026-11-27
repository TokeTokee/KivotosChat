package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Index zero is the bottom anchor, so resizing the composer preserves the latest message in layout. */
internal fun timelineIndex(messageIndex: Int, count: Int) = count - messageIndex

@Composable
internal fun ChatTimeline(messages:List<ChatMessage>,state:LazyListState,modifier:Modifier=Modifier,
    focusMessageId:String?=null,onFocusReached:(String)->Unit={},readingKey:String="",empty:@Composable ()->Unit,content:@Composable LazyItemScope.(ChatMessage)->Unit) {
    val context=androidx.compose.ui.platform.LocalContext.current
    val readingStore=remember(context){ChatReadingStore(context)}
    val previous=remember(readingKey){if(readingKey.isBlank())null else readingStore.read(readingKey)}
    val unreadOnEntry=remember(readingKey){unreadSince(messages,previous)}
    var readingDismissed by remember(readingKey){mutableStateOf(false)}
    val messageSnapshot=remember(readingKey){mutableStateOf(messages)}
    SideEffect{messageSnapshot.value=messages}
    DisposableEffect(readingKey,state){
        fun save(){
            val rows=messageSnapshot.value
            if(readingKey.isBlank()||rows.isEmpty()||state.layoutInfo.totalItemsCount==0)return
            val layout = state.layoutInfo
            val visible = layout.visibleItemsInfo.filter { item ->
                item.offset < layout.viewportEndOffset && item.offset + item.size > layout.viewportStartOffset
            }.mapNotNull { item ->
                rows.indexOfFirst { it.id == item.key && it.status in setOf("complete", "proactive") }
                    .takeIf { it >= 0 }?.let { it to item.index }
            }
            val (latest, itemIndex) = visible.maxByOrNull { it.first } ?: return
            val offset = state.firstVisibleItemScrollOffset.takeIf { state.firstVisibleItemIndex == itemIndex } ?: 0
            val position = ChatReading(rows[latest].id, offset, rows[latest].id)
            val saved = advanceChatReading(readingStore.read(readingKey), position, rows)
            readingStore.save(readingKey, saved)
        }
        val owner=context as? androidx.lifecycle.LifecycleOwner
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_PAUSE)save()}
        owner?.lifecycle?.addObserver(observer)
        onDispose{save();owner?.lifecycle?.removeObserver(observer)}
    }
    var followBottom by rememberSaveable(readingKey) {mutableStateOf(true)}
    var automaticScroll by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    suspend fun latest() {
        automaticScroll=true
        try {state.scrollToItem(0)}finally {automaticScroll=false}
    }
    LaunchedEffect(state) {
        snapshotFlow {Triple(state.isScrollInProgress,state.canScrollBackward,automaticScroll)}.collect {(moving,away,automatic)->
            if(!automatic && moving)followBottom=!away
            if(!away && !moving)followBottom=true
        }
    }
    LaunchedEffect(focusMessageId,messages.size){
        val id=focusMessageId
        val at=messages.indexOfFirst{it.id==id}
        if(id!=null&&at>=0){
            followBottom=false;automaticScroll=true
            try{state.scrollToItem(timelineIndex(at,messages.size));onFocusReached(id)}finally{automaticScroll=false}
        }
    }
    LaunchedEffect(state, readingKey, previous?.anchor, unreadOnEntry) {
        val anchor = previous?.anchor ?: return@LaunchedEffect
        if (unreadOnEntry == 0 || readingDismissed) return@LaunchedEffect
        snapshotFlow {
            val layout = state.layoutInfo
            layout.visibleItemsInfo.any { item ->
                item.key == anchor && item.offset < layout.viewportEndOffset &&
                    item.offset + item.size > layout.viewportStartOffset
            }
        }.first { it }
        readingDismissed = true
    }
    // No viewport-size dependency: reverse layout keeps the bottom pinned every animation frame.
    LaunchedEffect(messages){
        if(focusMessageId==null&&followBottom&&!state.isScrollInProgress)latest()
    }
    Box(modifier) {
        LazyColumn(state=state,reverseLayout=true,modifier=Modifier.fillMaxSize().semantics {contentDescription="聊天消息"},
            contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(10.dp,Alignment.Top)) {
            item(key="chat-bottom-anchor"){Spacer(Modifier.height(1.dp))}
            if(messages.isEmpty())item {empty()}
            items(messages.asReversed(),key={it.id},itemContent=content)
        }
        if(!readingDismissed&&previous!=null&&unreadOnEntry>0&&messages.any{it.id==previous.anchor})Surface(
            Modifier.align(Alignment.TopEnd).padding(10.dp),shape=androidx.compose.foundation.shape.RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.secondaryContainer,shadowElevation=2.dp){
            Row(verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={readingDismissed=true;followBottom=false;scope.launch{automaticScroll=true;try{state.scrollToItem(timelineIndex(messages.indexOfFirst{it.id==previous.anchor},messages.size),previous.offset)}finally{automaticScroll=false}}}){Text("↑ $unreadOnEntry 条新消息 · 上次读到这里")}
                AppIconButton(UiGlyph.Close,"隐藏上次阅读位置",onClick={readingDismissed=true})
            }
        }
        if(!followBottom && state.canScrollBackward)SmallFloatingActionButton(
            onClick={followBottom=true;scope.launch{latest()}},
            modifier=Modifier.align(Alignment.BottomEnd).padding(end=16.dp,bottom=12.dp).semantics{contentDescription="回到最新消息"},
            containerColor=MaterialTheme.colorScheme.primaryContainer,shape=CircleShape
        ){AppGlyph(UiGlyph.ArrowDown)}
    }
}
