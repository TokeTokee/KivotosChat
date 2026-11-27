package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun qqThumbDigest(bytes:ByteArray)=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
internal fun qqThumbnailCacheKey(server:String,credential:String,route:String,sticker:String):String {
    require(route.isNotBlank() && route.length<=100 && Regex("[a-f0-9]{64}").matches(sticker))
    return qqThumbDigest(org.json.JSONArray(listOf(server,credential,route,sticker)).toString().toByteArray(Charsets.UTF_8))
}
internal fun qqThumbnailSource(response:JSONObject,route:String,sticker:String):ByteArray {
    require(response.getString("routeId")==route && response.getString("stickerId")==sticker){"缩略图归属不一致。"}
    val encoded=response.getString("data")
    require(encoded.length in 1..1400000){"图片预览数据过大。"}
    val bytes=java.util.Base64.getDecoder().decode(encoded)
    require(bytes.size in 1..1024*1024 && qqThumbDigest(bytes)==sticker){"预览图片校验未通过。"}
    return bytes
}
private object QqThumbCache {
    val bitmaps=LruCache<String,Bitmap>(32)
    val loading=Semaphore(2)
}
private data class QqThumbResult(val bitmap:Bitmap?=null,val failed:Boolean=false)

@Composable
internal fun QqLibraryThumbnail(config:ApiConfig,route:String,sticker:String,label:String) {
    val key=remember(config.baseUrl,config.apiKey,route,sticker){qqThumbnailCacheKey(config.baseUrl,config.apiKey,route,sticker)}
    var retry by remember(key){mutableStateOf(0)}
    val result by produceState(QqThumbResult(),key,retry) {
        val cached=QqThumbCache.bitmaps.get(key)
        if(cached!=null){value=QqThumbResult(cached);return@produceState}
        value=try {
            QqThumbCache.loading.withPermit {
                val response=cloudRequest(config,"/cloud/messaging/manage",JSONObject().put("action","sticker-preview").put("routeId",route).put("stickerId",sticker),12000)
                val bitmap=withContext(Dispatchers.IO) {
                    val bytes=qqThumbnailSource(response,route,sticker)
                    val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                    require(bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192)
                    var sample=1;while(maxOf(bounds.outWidth,bounds.outHeight)/sample>160)sample*=2
                    requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply {inSampleSize=sample}))
                }
                QqThumbCache.bitmaps.put(key,bitmap);QqThumbResult(bitmap)
            }
        }catch(e:CancellationException){throw e}catch(e:Exception){QqThumbResult(failed=true)}
    }
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        result.bitmap?.let {Image(it.asImageBitmap(),label,Modifier.size(128.dp),contentScale=ContentScale.Fit)} ?: Box(Modifier.size(128.dp)) {
            Text(if(result.failed)"缩略图暂不可用" else "正在载入缩略图",style=MaterialTheme.typography.bodySmall)
        }
        if(result.failed)TextButton(onClick={retry++}){Text("重试缩略图")}
    }
}
