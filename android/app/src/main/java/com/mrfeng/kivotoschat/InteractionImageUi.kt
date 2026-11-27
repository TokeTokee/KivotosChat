package com.mrfeng.kivotoschat

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler

@Composable internal fun InteractionImageInfo(vm:ChatViewModel,message:ChatMessage){
    if(!message.detail.startsWith("interaction:")&&!message.detail.startsWith("mobile-discovery:"))return
    val source=interactionImageSource(message);val uri=LocalUriHandler.current
    if(source!=null){
        Text(source.optString("title")+" · "+source.optString("author")+" · "+source.optString("license"),style=MaterialTheme.typography.bodySmall)
        TextButton(onClick={if(validDiscoveryLink(source.optString("url")))uri.openUri(source.getString("url"))}){Text("图片真实来源")}
    }else vm.interactionImageJob(message.id)?.let{job->
        Text(when(job.optString("state")){"queued"->"图片排队检索中…";"fetching"->"正在查找并获取图片…";"failed"->"图片未取得："+job.optString("error");"cancelled"->"本次图片检索已取消";else->""},style=MaterialTheme.typography.bodySmall)
    }
}
