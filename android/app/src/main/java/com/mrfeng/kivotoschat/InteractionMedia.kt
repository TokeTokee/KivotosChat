package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI
import java.net.HttpURLConnection

internal fun interactionLimitReached(s:InteractionSettings,published:Int)=!s.continuous&&s.messageLimit>0&&published>=s.messageLimit
internal fun interactionPlanningConversation(c:Conversation,published:Int):Conversation {
    if(c.interaction.continuous||c.interaction.messageLimit==0)return c
    val remaining=(c.interaction.messageLimit-published).coerceAtLeast(1)
    return c.copy(interaction=c.interaction.copy(beats=minOf(c.interaction.beats,remaining),messageLimit=remaining))
}
internal fun validInteractionImage(url:String)=runCatching{val u=URI(url);u.scheme=="https"&&((u.host=="upload.wikimedia.org"&&u.path.startsWith("/wikipedia/commons/"))||(u.host=="raw.githubusercontent.com"&&Regex("/SchaleDB/SchaleDB/main/images/student/portrait/[0-9]+\\.webp").matches(u.path))||(u.host in setOf("i0.hdslb.com","i1.hdslb.com","i2.hdslb.com")&&u.path.startsWith("/bfs/archive/")))&&u.rawUserInfo==null&&u.port==-1&&u.rawFragment==null}.getOrDefault(false)
internal suspend fun cacheInteractionImage(context:Context,url:String,title:String):String=withContext(Dispatchers.IO){
    require(validInteractionImage(url)){"图片地址不是已核对的公开图片来源。"}
    val connection=URI(url).toURL().openConnection() as HttpURLConnection
    val data=try{connection.connectTimeout=15000;connection.readTimeout=30000;connection.instanceFollowRedirects=false;connection.setRequestProperty("User-Agent","KivotosChat/1.0 image viewer");require(connection.responseCode==200){"图片服务器未返回图片：HTTP ${connection.responseCode}"};connection.inputStream.use{readBounded(it,8*1024*1024)}}finally{connection.disconnect()}
    cacheInteractionImageBytes(context,data,title)
}
internal suspend fun cacheInteractionImageBytes(context:Context,data:ByteArray,title:String):String=withContext(Dispatchers.IO){
    require(data.size<=8*1024*1024){"图片文件过大。"}
    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(data,0,data.size,bounds)
    require(bounds.outWidth>0&&bounds.outHeight>0&&bounds.outWidth.toLong()*bounds.outHeight<=32000000){"图片尺寸无效或过大。"}
    val opts=BitmapFactory.Options().apply{inSampleSize=maxOf(1,maxOf(bounds.outWidth,bounds.outHeight)/1600)}
    val bitmap=BitmapFactory.decodeByteArray(data,0,data.size,opts) ?: error("图片解码失败。")
    StickerStore(context).addBitmap(bitmap,title.take(60).ifBlank{"公开图片"},register=false).id
}
internal fun interactionImageSource(message:ChatMessage)=message.detail.substringAfter("\nimage-source:","").takeIf{it.isNotBlank()}?.let{runCatching{JSONObject(it)}.getOrNull()}
