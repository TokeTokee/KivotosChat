package com.mrfeng.kivotoschat

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI

internal fun screenViewRequest(action: String): JSONObject {require(action in setOf("status","frame"));return JSONObject().put("action",action)}
internal fun screenViewEnvelope(raw: JSONObject,action: String) {require(raw.getString("schema")=="kivotos-screen-view-v1" && raw.getString("source")=="pc-plugin" && raw.getString("action")==action) {"桌面查看接口未更新或格式不匹配。"}}
internal fun requireDesktopViewingEndpoint(config: ApiConfig,expectedEndpoint: String?) {
    require(expectedEndpoint==null || (expectedEndpoint.isNotBlank() && remoteTaskEndpoint(config)==expectedEndpoint)) {"当前连接与来源电脑不同，请恢复原连接；没有读取其他电脑画面。"}
}
internal fun validateScreenDimensions(width: Int,height: Int) {require(width in 1..960 && height in 1..960) {"桌面画面尺寸异常。"}}
internal suspend fun requestScreenView(config: ApiConfig,action: String,control: ReplyControl): JSONObject = withContext(Dispatchers.IO) {
    validateOpenClawTaskConfig(config)
    val connection=URI(remoteTaskEndpoint(config)+"/screen-view").toURL().openConnection() as HttpURLConnection
    try {
        control.attach(connection);control.checkStopped();connection.requestMethod="POST";connection.instanceFollowRedirects=false
        connection.connectTimeout=10000;connection.readTimeout=25000;connection.useCaches=false;connection.doOutput=true
        connection.setRequestProperty("Authorization","Bearer ${config.apiKey}");connection.setRequestProperty("Content-Type","application/json; charset=utf-8");connection.setRequestProperty("Cache-Control","no-store")
        val body=screenViewRequest(action).toString().toByteArray(Charsets.UTF_8);connection.setFixedLengthStreamingMode(body.size);connection.outputStream.use {it.write(body)}
        val code=connection.responseCode
        require(code==200) {when(code) {403->"电脑端查看授权未开启或已到期，请在电脑上开启短时查看。";404->"请先更新电脑插件和服务器的桌面查看接口。";409,429->"桌面暂忙，请稍后手动刷新。";else->"桌面节点或网关不可用（HTTP $code）。"}}
        val bytes=connection.inputStream.use {readBounded(it,2100000)};control.checkStopped()
        JSONObject(bytes.toString(Charsets.UTF_8)).also {screenViewEnvelope(it,action)}
    } finally {control.detach();connection.disconnect()}
}
private fun viewerOwner(context: Context): LifecycleOwner? {var current=context;repeat(12){if(current is LifecycleOwner)return current as LifecycleOwner;current=(current as? ContextWrapper)?.baseContext?:return null};return null}
@Composable
internal fun DesktopViewDialog(vm: ChatViewModel,expectedEndpoint: String?=null,dismiss: ()->Unit) {
    var accessSettings by remember {mutableStateOf(false)}
    if(accessSettings)DesktopAccessDialog(vm,expectedEndpoint){accessSettings=false}
    val scope=rememberCoroutineScope();val context=LocalContext.current;val lifecycle=remember(context){viewerOwner(context)}
    var foreground by remember {mutableStateOf(lifecycle?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED)==true)}
    var running by remember {mutableStateOf(false)};var loading by remember {mutableStateOf(false)}
    var bitmap by remember {mutableStateOf<Bitmap?>(null)};var expiresAt by remember {mutableStateOf(0L)}
    var notice by remember {mutableStateOf("先检查连接。画面只在本页内存显示，不存进聊天、任务或备份。")}
    var active by remember {mutableStateOf<ReplyControl?>(null)};var job by remember {mutableStateOf<Job?>(null)}
    fun stop(clear: Boolean=true) {running=false;active?.stop();job?.cancel();active=null;loading=false;if(clear)bitmap=null}
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver {_,event->if(event==Lifecycle.Event.ON_STOP){foreground=false;stop();notice="已停止刷新并清除画面。返回前台后请手动开始。"}else if(event==Lifecycle.Event.ON_RESUME)foreground=true}
        lifecycle?.lifecycle?.addObserver(observer)
        onDispose {lifecycle?.lifecycle?.removeObserver(observer);stop()}
    }
    fun fetch(action: String) {
        if(loading||!foreground)return
        val control=ReplyControl();active=control;loading=true
        job=scope.launch {
            try {
                val config=vm.openClawStore.load();control.checkStopped()
                requireDesktopViewingEndpoint(config,expectedEndpoint)
                val raw=requestScreenView(config,action,control);control.checkStopped()
                require(foreground && vm.openClawStore.load()==config) {"连接设置或前台状态已改变。"}
                if(action=="status") {
                    val connected=raw.getBoolean("connected");val enabled=raw.getBoolean("viewEnabled")
                    notice=if(!raw.getBoolean("configured")) "桌面节点尚未安装绑定。" else if(!connected) "桌面节点未连接，请确认电脑已登录 Windows。" else if(!enabled) "桌面节点在线；请在电脑开启短时查看授权。" else "桌面节点在线，查看已授权。点击刷新或开始定时查看。"
                } else {
                    require(raw.getString("mimeType")=="image/jpeg");val width=raw.getInt("width");val height=raw.getInt("height");validateScreenDimensions(width,height)
                    val encoded=raw.getString("base64");require(encoded.length in 1..2000000)
                    val expiry=raw.getLong("expiresAt");require(expiry>System.currentTimeMillis()) {"查看授权已到期。"}
                    val picture=withContext(Dispatchers.IO) {
                        val bytes=Base64.decode(encoded,Base64.DEFAULT);require(bytes.size<=1500000)
                        val bounds=BitmapFactory.Options().apply {inJustDecodeBounds=true};BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                        require(bounds.outWidth==width && bounds.outHeight==height);require(bounds.outMimeType=="image/jpeg")
                        BitmapFactory.decodeByteArray(bytes,0,bytes.size)?:error("画面解码失败。")
                    }
                    control.checkStopped();require(foreground && active===control && vm.openClawStore.load()==config);bitmap=picture;expiresAt=expiry;notice="已刷新 · ${width}×${height} · ${java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(raw.getLong("capturedAt")))}"
                }
            }catch(e:Exception){if(e !is CancellationException && active===control){running=false;bitmap=null;notice=e.message?:"桌面画面读取失败。"}}
            finally{if(active===control){active=null;loading=false}}
        }
    }
    LaunchedEffect(running,foreground) {while(running&&foreground){if(!loading)fetch("frame");delay(3000)}}
    LaunchedEffect(expiresAt) {if(expiresAt>0){delay((expiresAt-System.currentTimeMillis()).coerceAtLeast(0));if(expiresAt<=System.currentTimeMillis()){stop();notice="查看授权已到期，画面已清除。"}}}
    TaskPage("查看电脑桌面",{stop();dismiss()}) {
        Text("当前 Windows 桌面 · 只查看",style=MaterialTheme.typography.titleMedium)
        Text("定时画面约每3秒刷新；不发送鼠标、键盘，也不调用聊天模型。电脑必须已登录。暂停、关闭本页或切后台会停止取图并清除画面。")
        Row {TextButton(enabled=!loading && foreground,onClick={fetch("status")}) {Text("检查连接")};TextButton(enabled=!loading && foreground,onClick={fetch("frame")}) {Text("刷新画面")}}
        TextButton(enabled=foreground,onClick={if(running){stop();notice="已暂停并清除画面。"}else running=true}) {Text(if(running) "暂停查看" else "开始定时查看")}
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(notice)
        bitmap?.let {Image(it.asImageBitmap(),"当前电脑桌面画面",Modifier.fillMaxWidth().heightIn(max=600.dp))}
        TextButton(onClick={stop();accessSettings=true}){Text("打开查看 / 控制授权开关")}
        Text("查看和操作分别授权。可从授权开关向电脑发起请求，在电脑弹窗确认；任务执行仍需单独确认。",style=MaterialTheme.typography.bodySmall)
    }
}
