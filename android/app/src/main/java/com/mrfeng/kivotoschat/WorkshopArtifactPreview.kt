package com.mrfeng.kivotoschat
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun workshopVerifiedBytes(value:JSONObject,name:String,hash:String):ByteArray {
    require(validWorkshopName(name)&&value.getString("name")==name&&Regex("[a-f0-9]{64}").matches(hash)&&value.getString("sha256")==hash){"产物身份不一致，未显示预览。"}
    val bytes=java.util.Base64.getDecoder().decode(value.getString("data"))
    require(bytes.size in 1..512*1024){"产物大小无效。"}
    val actual=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    require(actual==hash){"产物SHA256不一致，未显示预览。"}
    return bytes
}
@Composable internal fun WorkshopArtifactPreview(config:ApiConfig,jobId:String,file:JSONObject){
    val name=file.getString("name");val hash=file.getString("sha256");val idx=file.getInt("idx")
    var bitmap by remember(jobId,hash){mutableStateOf<Bitmap?>(null)}
    var notice by remember(jobId,hash){mutableStateOf("正在读取已生成图片…")}
    LaunchedEffect(companionSourceKey(config),jobId,hash,idx){
        try{
            val value=workshopRpc(config,JSONObject().put("action","artifact").put("id",jobId).put("idx",idx))
            bitmap=withContext(Dispatchers.IO){
                val bytes=workshopVerifiedBytes(value,name,hash)
                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                require(bounds.outWidth in 1..8192&&bounds.outHeight in 1..8192&&bounds.outWidth.toLong()*bounds.outHeight<=32000000){"图片过大，请保存后查看。"}
                var sample=1;while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1024)sample*=2
                requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample}))
            }
        }catch(e:CancellationException){throw e}catch(e:Exception){notice=e.message ?: "预览暂不可用，可保存文件查看。"}
    }
    bitmap?.let{Image(it.asImageBitmap(),contentDescription=name,modifier=Modifier.fillMaxWidth().heightIn(max=320.dp))} ?: Text(notice)
}
