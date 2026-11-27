package com.mrfeng.kivotoschat

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** The temporary view opens the existing extension IndexedDB origin, including pre-sync installs.
 * Only packaged host code runs here. Data is passed after navigation, outside HTML parsing.
 */
private class TransferChannel {
    val result=CompletableDeferred<String>()
    private val body=StringBuilder()
    @JavascriptInterface fun part(value:String){body.append(value)}
    @JavascriptInterface fun finish(){result.complete(body.toString())}
    @JavascriptInterface fun fail(message:String){result.completeExceptionally(IllegalArgumentException(message))}
}

@SuppressLint("SetJavaScriptEnabled")
internal suspend fun transferInVault(c:Context,input:String):String{
    val source=withContext(Dispatchers.IO){listOf("chat-extension-vault.js","chat-extension-transfer.js").joinToString("\n"){file->c.assets.open(file).bufferedReader().use{it.readText()}}}
    return withContext(Dispatchers.Main.immediate){
        val view=WebView(c)
        val channel=TransferChannel()
        val loaded=CompletableDeferred<Unit>()
        try{
            view.settings.javaScriptEnabled=true
            view.settings.domStorageEnabled=true
            view.settings.allowFileAccess=false
            view.settings.allowContentAccess=false
            view.settings.blockNetworkLoads=true
            view.addJavascriptInterface(channel,"Transfer")
            view.webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                override fun onRenderProcessGone(view:WebView,detail:android.webkit.RenderProcessGoneDetail):Boolean{
                    val failure=IllegalStateException("扩展存储渲染进程已退出");loaded.completeExceptionally(failure);channel.result.completeExceptionally(failure);return true
                }
                override fun onPageFinished(view:WebView,url:String){loaded.complete(Unit)}
            }
            val runner="""let parts=[];async function start(){try{
                const input=JSON.parse(parts.join(''));parts=[];
                const result=input.cleanup?await createExtensionVault(input.extension).purge(input.scope,input.id,input.keepSource):await runManualExtensionTransfer(input.library,input.prefs,input.baseline,input.wire,input.publish,createExtensionVault);
                const json=JSON.stringify(result);for(let i=0;i<json.length;){let end=Math.min(i+32000,json.length);
                if(end<json.length&&json.charCodeAt(end-1)>=0xd800&&json.charCodeAt(end-1)<=0xdbff)end--;
                Transfer.part(json.slice(i,end));i=end}Transfer.finish()}catch(e){Transfer.fail(String(e))}}"""
            view.loadDataWithBaseURL("https://panel.invalid/","<meta charset=utf-8><script>"+source+"\n"+runner+"</script>","text/html","UTF-8",null)
            withTimeout(45000){
                loaded.await()
                var at=0
                while(at<input.length){
                    var end=minOf(at+32000,input.length)
                    if(end<input.length&&input[end-1].isHighSurrogate())end--
                    view.evaluateJavascript("parts.push("+JSONObject.quote(input.substring(at,end))+");void 0",null)
                    at=end
                }
                view.evaluateJavascript("void start()",null)
                channel.result.await()
            }
        }finally{view.removeJavascriptInterface("Transfer");view.stopLoading();view.destroy()}
    }
}

internal object ExtensionTransfer {
    private var lastInput:Map<String,*>?=null
    private var lastShared:Map<String,String>?=null
    private var lastPublish:Boolean?=null
    suspend fun reconcile(c:Context,publish:Boolean,active:()->Boolean){
        val prefs=c.getSharedPreferences("chat-extensions-v1",0)
        val original=prefs.all
        val raw=original["library"] as? String ?: "{}"
        val shared=DeviceContinuity.shared
        if(original==lastInput && lastPublish==publish){
            val last=lastShared
            if(last===shared || last!=null && last.all{(key,value)->!key.startsWith("addon/") && key!="addonlocal/baseline" || shared[key]==value} &&
                shared.keys.none{(it.startsWith("addon/")||it=="addonlocal/baseline") && it !in last}){
                lastShared=shared;return
            }
        }
        val data=withContext(Dispatchers.Default){
            val lib=JSONObject(raw)
            val vars=JSONObject()
            for((key,value) in original){
                if(value !is String || !key.startsWith("["))continue
                val a=runCatching{JSONArray(key)}.getOrNull()?:continue
                when{
                    a.length()==2&&a.optString(0)=="tavern-helper"->vars.put(JSONArray(listOf("chat-extension-vars","tavern-helper",a.getString(1))).toString(),value)
                    a.optString(0)=="chat-extension-shared"&&a.optString(1)=="tavern-helper"->vars.put(key,value)
                }
            }
            val wire=JSONObject()
            for((key,value) in shared)if(key.startsWith("addon/"))wire.put(key,JSONObject(value))
            JSONObject().put("library",lib).put("prefs",vars).put("wire",wire).put("publish",publish)
                .put("baseline",JSONObject(shared["addonlocal/baseline"]?:"{}")).toString()
        }?:return
        if(!active())return
        val plan=withContext(Dispatchers.Default){JSONObject(transferInVault(c,data))}
        if(!active())return
        check(prefs.all==original && shared===DeviceContinuity.shared){"插件或同步资料刚刚更新，稍后继续同步"}
        val edit=prefs.edit()
        val offer=plan.optJSONObject("offer")
        if(offer!=null)edit.putString("wifi-layer-offer",offer.toString())
        plan.optJSONObject("library")?.let{incoming->
            val lib=JSONObject(raw)
            if(offer!=null&&!lib.has("extension")&&!lib.has("detachedOwner"))lib.put("detachedOwner",offer.optString("id"))
            lib.put("scripts",incoming.getJSONArray("scripts")).put("registry",incoming.getJSONObject("registry")).put("epoch",UUID.randomUUID().toString())
            edit.putString("library",lib.toString())
        }
        val changedPrefs=plan.getJSONObject("prefs")
        for(key in changedPrefs.keys()){
            val a=JSONArray(key)
            val dest=if(a.getString(0)=="chat-extension-vars")JSONArray(listOf("tavern-helper",a.getString(2))).toString() else a.toString()
            if(changedPrefs.isNull(key))edit.remove(dest) else edit.putString(dest,changedPrefs.getString(key))
        }
        if(offer!=null||plan.optJSONObject("library")!=null||changedPrefs.length()>0)check(edit.commit()){"无法保存同步脚本资料"}
        val next=shared.toMutableMap()
        val updates=plan.getJSONObject("outgoing")
        for(key in updates.keys()){if(updates.isNull(key))next.remove(key) else next[key]=updates.getJSONObject(key).toString()}
        next["addonlocal/baseline"]=plan.getJSONObject("baseline").toString()
        if(next!=shared)DeviceContinuity.save(c,next)
        lastInput=prefs.all;lastShared=DeviceContinuity.shared;lastPublish=publish
    }
}

