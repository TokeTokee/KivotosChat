package com.mrfeng.kivotoschat

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*

@Composable internal fun NtfySettingsScreen(defaultBase:String,close:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val store=remember{NtfyStore(context)}
    var base by remember{mutableStateOf(defaultBase)};var topic by remember{mutableStateOf("kivotos-chat")};var token by remember{mutableStateOf("")};var username by remember{mutableStateOf("")}
    var enabled by remember{mutableStateOf(store.enabled())};var loading by remember{mutableStateOf(true)};var working by remember{mutableStateOf(false)};var status by remember{mutableStateOf("")};var notice by remember{mutableStateOf("")}
    var testAfterPermission by remember { mutableStateOf(false) }
    fun testNotification() = ChatNotifications.push(context, NtfyMessage("local-test", System.currentTimeMillis() / 1000,
        "通知显示测试", "看见这条消息，表示系统通知已开启。", null, null))
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && testAfterPermission) testNotification()
        if (!allowed) notice = "请在系统设置允许 KivotosChat 的通知。"
        testAfterPermission = false
    }
    LaunchedEffect(Unit){try{val c=store.credentials.load();if(c.baseUrl.isNotBlank()){base=c.baseUrl;topic=c.model;token=c.apiKey;username=c.intentModel}}catch(e:Exception){notice=e.message.orEmpty()}finally{loading=false}}
    LaunchedEffect(Unit){while(true){enabled=store.enabled();val p=store.prefs;status=p.getString("status","尚未连接").orEmpty()+p.getLong("receivedAt",0).takeIf{it>0}?.let{"\n最近接收："+java.text.SimpleDateFormat("MM-dd HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(it))}.orEmpty();delay(1000)}}
    fun config()=ApiConfig(base.trim().trimEnd('/'),token,topic.trim(),intentModel=username.trim()).also{ntfyEndpoint(it.baseUrl,it.model)}
    TaskPage("内置 ntfy 通知",close){
        Text("默认定时检查云端消息。需要实时接收时，可以开启下方的 ntfy 订阅；开启后 Android 会显示常驻通知。")
        ExpandableManagement("这些信息在哪里找？","可以沿用原ntfy App中已经能收到通知的订阅。"){
            Text("打开ntfy App，进入原来的订阅，查看订阅详情中的服务器地址和主题。服务器地址不包含末尾主题；这套程序发布通知的主题为kivotos-chat。")
            Text("如果原来用用户名和密码登录，可填写相同账号；若使用ntfy访问令牌，就把用户名留空，只填令牌。客户端未必能显示已保存的密码或令牌，找不到时可从你自己的服务器配置查看原NTFY_TOKEN。")
            Text("聊天服务器访问令牌、DeepSeek API Key与ntfy凭据各不相同。填好后先点下方只读检查，检查通过再开启接收。")
        }
        OutlinedTextField(base,{base=it},Modifier.fillMaxWidth(),label={Text("ntfy HTTPS服务器地址（不含主题）")},enabled=!loading&&!working,singleLine=true)
        OutlinedTextField(topic,{topic=it},Modifier.fillMaxWidth(),label={Text("主题")},enabled=!loading&&!working,singleLine=true)
        OutlinedTextField(username,{username=it},Modifier.fillMaxWidth(),label={Text("用户名（使用访问令牌时留空）")},enabled=!loading&&!working,singleLine=true)
        OutlinedTextField(token,{token=it},Modifier.fillMaxWidth(),label={Text(if(username.isBlank())"ntfy访问令牌（不是聊天服务器令牌）"else"ntfy密码")},visualTransformation=PasswordVisualTransformation(),enabled=!loading&&!working,singleLine=true)
        Text("凭据加密保存在本机，不进入聊天或备份。请使用原ntfy订阅的地址与凭据。")
        Text(if(enabled)"实时接收已开启"else"实时接收已关闭",style=MaterialTheme.typography.titleMedium)
        Text(status)
        Text("系统通知："+if(context.getSystemService(NotificationManager::class.java).areNotificationsEnabled())"已允许"else"未允许，请开启")
        Button(enabled=!loading&&!working,onClick={working=true;scope.launch{try{
            val c=config();store.credentials.save(c)
            context.stopService(Intent(context,NtfyReceiverService::class.java))
            store.setEnabled(true);enabled=true;startNtfy(context)
            if(Build.VERSION.SDK_INT>=33)permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            notice="已保存，正在建立订阅连接。"
        }catch(e:Exception){notice=e.message.orEmpty()}finally{working=false}}}){Text(if (enabled) "保存并重新连接" else "开启实时接收（显示常驻通知）")}
        OutlinedButton(enabled=enabled,onClick={store.setEnabled(false);enabled=false;context.stopService(Intent(context,NtfyReceiverService::class.java))}){Text("关闭实时接收")}
        TextButton(enabled=!loading&&!working,onClick={working=true;scope.launch{try{val c=config();notice=withContext(Dispatchers.IO){val conn=ntfyConnection(c,"latest",true);try{val code=conn.responseCode;if(code==200)"订阅接口可访问，认证通过（只读，未发送通知）。"else"订阅检查 HTTP $code"}finally{conn.disconnect()}}}catch(e:Exception){notice="订阅检查失败："+e.message}finally{working=false}}}){Text("只读检查地址与认证")}
        TextButton(onClick = {
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                testAfterPermission = true
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else testNotification()
        }) { Text("测试一条系统通知") }
        TextButton(onClick = {
            context.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("打开系统通知设置") }
        if(notice.isNotBlank())Text(notice)
        Text("定时检查的实际间隔由系统安排，打开应用时也会自动收取。", style=MaterialTheme.typography.bodySmall)
    }
}
