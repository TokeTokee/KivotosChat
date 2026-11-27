package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun AvatarCropDialog(uri:Uri,save:(Bitmap)->Unit,close:()->Unit){
    val context=LocalContext.current
    var bitmap by remember(uri){mutableStateOf<Bitmap?>(null)};var issue by remember(uri){mutableStateOf("")}
    var zoom by remember(uri){mutableFloatStateOf(1f)};var x by remember(uri){mutableFloatStateOf(.5f)};var y by remember(uri){mutableFloatStateOf(.5f)}
    LaunchedEffect(uri){try{bitmap=withContext(Dispatchers.IO){readPreparedImage(context,uri)}}catch(e:Exception){issue=e.message.orEmpty()}}
    DisposableEffect(bitmap){val old=bitmap;onDispose{old?.recycle()}}
    AlertDialog(onDismissRequest=close,title={Text("裁剪头像")},text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        val source=bitmap
        if(source==null)Text(issue.ifBlank{"正在读取并压缩图片…"})else{
            val side=minOf(source.width,source.height)/zoom
            val draw=source.asImageBitmap()
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).pointerInput(source){detectTransformGestures{_,pan,scale,_->
                zoom=(zoom*scale).coerceIn(1f,4f)
                val currentSide=minOf(source.width,source.height)/zoom
                x=(x-pan.x*currentSide/size.width/(source.width-currentSide).coerceAtLeast(1f)).coerceIn(0f,1f)
                y=(y-pan.y*currentSide/size.height/(source.height-currentSide).coerceAtLeast(1f)).coerceIn(0f,1f)
            }}){Canvas(Modifier.fillMaxSize()){
                drawImage(draw,srcOffset=androidx.compose.ui.unit.IntOffset(((source.width-side)*x).toInt(),((source.height-side)*y).toInt()),srcSize=androidx.compose.ui.unit.IntSize(side.toInt().coerceAtLeast(1),side.toInt().coerceAtLeast(1)),dstSize=androidx.compose.ui.unit.IntSize(size.width.toInt(),size.height.toInt()))
                drawCircle(Color.White.copy(alpha=.6f),style=Stroke(2.dp.toPx()))
            }}
            Text("拖动定位，双指或下方滑块缩放。保存为方形头像，圆形为聊天显示范围。")
            Slider(zoom,{zoom=it},valueRange=1f..4f)
            Row{TextButton(onClick={x=.5f;y=.5f;zoom=1f}){Text("居中重置")}}
        }
        Text("超过5MB的原图会自动缩小；原文件保留，动图使用首帧。",style=MaterialTheme.typography.bodySmall)
    }},confirmButton={TextButton(enabled=bitmap!=null,onClick={bitmap?.let{save(avatarCrop(it,zoom,x,y))};close()}){Text("使用此裁剪")}},dismissButton={TextButton(onClick=close){Text("取消")}})
}
