package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun qqStickerPayload(route:String,revision:Int,label:String,mood:String,bytes:ByteArray):JSONObject {
    require(route.isNotBlank() && revision>0 && label.trim().length in 1..60 && qqMoodLabels.any {it.first==mood})
    require(bytes.isNotEmpty() && bytes.size<=140*1024){"表情图片需在140KB以内。"}
    return JSONObject().put("action","sticker-save").put("routeId",route).put("revision",revision)
        .put("label",label.trim()).put("mood",mood).put("enabled",true).put("data",java.util.Base64.getEncoder().encodeToString(bytes))
}

internal fun qqStickerUploadBytes(raw:ByteArray):ByteArray {
    val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(raw,0,raw.size,bounds)
    require(bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192){"本机素材图片无效或尺寸过大。"}
    if(raw.size<=140*1024)return raw
    var sample=1
    while(maxOf(bounds.outWidth,bounds.outHeight)/sample>512)sample*=2
    var bitmap=BitmapFactory.decodeByteArray(raw,0,raw.size,BitmapFactory.Options().apply {inSampleSize=sample}) ?: error("图片解码失败。")
    try {
        repeat(5) {
            val output=ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.WEBP,80,output)){"图片压缩失败。"}
            val bytes=output.toByteArray()
            if(bytes.size<=140*1024)return bytes
            val smaller=Bitmap.createScaledBitmap(bitmap,(bitmap.width*3/4).coerceAtLeast(1),(bitmap.height*3/4).coerceAtLeast(1),true)
            if(smaller!==bitmap)bitmap.recycle()
            bitmap=smaller
        }
        error("这张素材压缩后仍过大，请选择更小的图片。")
    } finally {bitmap.recycle()}
}

@Composable
internal fun QqStickerLibrary(vm:ChatViewModel,route:JSONObject,close:()->Unit) {
    val id=route.getString("id");val revision=route.getInt("revision")
    var label by remember {mutableStateOf("")}
    var mood by remember {mutableStateOf("smile")}
    var choosing by remember {mutableStateOf(false)}
    var remove by remember {mutableStateOf<String?>(null)}
    var tagging by remember {mutableStateOf<String?>(null)}
    var preview by remember {mutableStateOf(false)}
    var describing by remember {mutableStateOf<String?>(null)}
    var caption by remember {mutableStateOf("")}
    var reviewOpen by remember {mutableStateOf(false)}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)vm.importQqLocalSticker(uri,label)}
    LaunchedEffect(id){vm.messagingAction(JSONObject().put("action","sticker-list").put("routeId",id))}
    TaskPage("QQ表情包素材库",{vm.clearMessagingStickerPreview();close()}) {
        Text("仅用于${if(route.getString("kind")=="group")"群" else "私聊"} ${route.getString("peer")}",style=MaterialTheme.typography.titleMedium)
        Text("这里管理本绑定自动收藏或手动发布的素材，不会分享给其他绑定。缩略图自动载入；动图显示首帧，发送仍保留原GIF。原来的素材预览可查看更大画面。自动收藏与视觉收藏在绑定设置中开启；这里只管理素材，不立即发送QQ消息。")
        Text(vm.messagingNotice)
        Button(enabled=!vm.busy,onClick={reviewOpen=true}){Text("批量AI重写用途与情绪 · 逐张审核")}
        OutlinedButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","sticker-list").put("routeId",id))}){Text("刷新已发布素材")}
        val state=vm.messagingStickerLibrary?.takeIf {it.optString("routeId")==id}
        val items=state?.optJSONArray("items")
        if(items!=null) {
            Text("本绑定已发布 ${items.length()}/32 张",style=MaterialTheme.typography.titleSmall)
            for(index in 0 until items.length()) {
                val item=items.getJSONObject(index)
                OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
                    QqLibraryThumbnail(vm.cloudConfig,id,item.getString("id"),item.getString("label"))
                    Text(item.getString("label"))
                    Text("情绪：${qqMoodLabels.firstOrNull {it.first==item.getString("mood")}?.second ?: item.getString("mood")} · ${item.optInt("size")/1024}KB")
                    if(item.optString("caption").isNotBlank())Text("用途：${item.optString("caption")}")
                    if(item.optString("visibleText").isNotBlank())Text("图中文字：${item.optString("visibleText")}")
                    TextButton(enabled=!vm.busy,onClick={describing=item.getString("id");caption=item.optString("caption")}){Text("补充／修改图意与用途")}
                    if(item.optInt("enabled")==0)Text("待分类或未启用，不会自动搭配。QQ明确要求发一张时，可使用未分类表情包。")
                    TextButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","sticker-preview").put("routeId",id).put("stickerId",item.getString("id"))){if(it)preview=true}}){Text("查看素材预览")}
                    Box {
                        TextButton(enabled=!vm.busy,onClick={tagging=item.getString("id")}){Text("调整情绪并启用")}
                        DropdownMenu(expanded=tagging==item.getString("id"),onDismissRequest={tagging=null}) {
                            qqMoodLabels.forEach {(key,name)->DropdownMenuItem(text={Text(name)},onClick={tagging=null;vm.messagingAction(JSONObject().put("action","sticker-tag").put("routeId",id).put("revision",state?.optInt("revision",revision) ?: revision).put("stickerId",item.getString("id")).put("mood",key))})}
                        }
                    }
                    TextButton(enabled=!vm.busy,onClick={remove=item.getString("id")}){Text("从此QQ绑定移除")}
                }}
            }
        }
        HorizontalDivider()
        OutlinedTextField(label,{label=it.take(60)},label={Text("导入图片的名称，例如：开心挥手")},enabled=!vm.busy)
        OutlinedButton(enabled=!vm.busy && label.trim().isNotBlank(),onClick={picker.launch(arrayOf("image/*"))}){Text("选择图片加入本机表情库")}
        Text("本机导入为静态素材，动图取首帧；上传较大图片时自动压缩。不会改动原图。")
        Box {
            OutlinedButton(onClick={choosing=true}){Text("发布情绪：${qqMoodLabels.first {it.first==mood}.second}")}
            DropdownMenu(expanded=choosing,onDismissRequest={choosing=false}){qqMoodLabels.forEach {(key,name)->DropdownMenuItem(text={Text(name)},onClick={mood=key;choosing=false})}}
        }
        vm.stickers.forEach {sticker->OutlinedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp)){
            StickerImage(sticker.id,sticker.label);Text(sticker.label)
            TextButton(enabled=!vm.busy,onClick={vm.publishQqSticker(id,revision,sticker,mood)}){Text("发布到此QQ绑定")}
        }}}
        Text("最后在绑定的“编辑／重新发布”中开启“允许她选用本绑定的表情包素材”。她会按语境选择，不保证每条都发送；默认至少间隔3条回复和60秒。")
    }
    describing?.let {stickerId->AlertDialog(onDismissRequest={if(!vm.busy)describing=null},title={Text("这张表情适合怎样用？")},text={Column {
        Text("例如：蓝色小人切换平静模式，用于自己冷静下来；不是嘲笑对方。这里只保存选图参考，不调用模型或发送QQ消息。")
        OutlinedTextField(caption,{caption=it.take(160)},label={Text("图意和使用场景（最多160字）")},enabled=!vm.busy)
    }},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","sticker-describe").put("routeId",id).put("revision",vm.messagingStickerLibrary?.optInt("revision",revision) ?: revision).put("stickerId",stickerId).put("caption",caption)){if(it)describing=null}}){Text("保存用途")}},dismissButton={TextButton(enabled=!vm.busy,onClick={describing=null}){Text("取消")}})}
    if(reviewOpen)QqStickerReviewPanel(vm,route){reviewOpen=false;vm.messagingAction(JSONObject().put("action","sticker-list").put("routeId",id))}
    if(preview)vm.messagingStickerPreview?.takeIf {it.optString("routeId")==id}?.let {item->
        val bitmap by produceState<Bitmap?>(null,item.optString("stickerId")) {
            value=withContext(Dispatchers.IO){runCatching {
                val bytes=java.util.Base64.getDecoder().decode(item.getString("data"))
                val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                require(bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192)
                var sample=1;while(maxOf(bounds.outWidth,bounds.outHeight)/sample>512)sample*=2
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply {inSampleSize=sample})
            }.getOrNull()}
        }
        AlertDialog(onDismissRequest={preview=false;vm.clearMessagingStickerPreview()},title={Text(item.getString("label"))},text={Column {
            bitmap?.let {Image(it.asImageBitmap(),item.getString("label"),Modifier.sizeIn(maxWidth=260.dp,maxHeight=300.dp))} ?: Text("正在读取预览，或此素材无法在手机预览。")
            if(item.optString("mime")=="image/gif")Text("预览显示首帧，QQ发送保留原GIF。")
        }},confirmButton={TextButton(onClick={preview=false;vm.clearMessagingStickerPreview()}){Text("关闭预览")}})
    }
    remove?.let {stickerId->AlertDialog(onDismissRequest={if(!vm.busy)remove=null},title={Text("移除此QQ素材？")},text={Text("只删除这个绑定的服务器素材，不删除本机表情库或原图。已提交发送的内容无法撤回。")},confirmButton={TextButton(enabled=!vm.busy,onClick={vm.messagingAction(JSONObject().put("action","sticker-remove").put("routeId",id).put("revision",vm.messagingStickerLibrary?.optInt("revision",revision) ?: revision).put("stickerId",stickerId)){if(it)remove=null}}){Text("确认移除")}},dismissButton={TextButton(onClick={remove=null}){Text("取消")}})}
}
