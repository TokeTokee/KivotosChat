package com.mrfeng.kivotoschat

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.*

internal fun chatHtmlPatternForTrust(source:String)=source.contains("<html",true)||source.contains("\u0060\u0060\u0060html",true)
internal fun scriptFloorStamp(text:String)="installed-floor:"+android.util.Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()),android.util.Base64.NO_WRAP)
internal fun floorHtml(text:String)=Regex("(?ims)^\\s*\u0060{3}html?\\s*\\n(.*?)^\\s*\u0060{3}").find(text)?.groupValues?.get(1)?:text
internal data class CardFloor(val id:String,val title:String,val html:String,val side:String)
internal fun cardFrames(rows:JSONArray?):List<CardFloor> {
    if(rows==null)return emptyList()
    require(rows.length()<=32)
    return (0 until rows.length()).map{index->
        val o=rows.getJSONObject(index)
        CardFloor(o.getString("id"),o.optString("title"),o.getString("html").also{require(it.length<=40000)},o.getString("side"))
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable internal fun RichCardFloor(card:CardFloor){
    val context=LocalContext.current
    val page=remember{context.assets.open("rich-floor.html").bufferedReader().use{it.readText()}}
    val colors=MaterialTheme.colorScheme
    fun css(rgb:Int)="#%06x".format(rgb and 0xffffff)
    val theme=JSONObject().put("dark",colors.surface.luminance()<0.4f).put("bg",css(colors.surface.toArgb())).put("ink",css(colors.onSurface.toArgb())).put("font",MaterialTheme.typography.bodyMedium.fontSize.value*LocalDensity.current.fontScale)
    val content=JSONObject().put("html",card.html).put("theme",theme).toString()
    val latest by rememberUpdatedState(content)
    var height by remember{mutableIntStateOf(96)}
    var expanded by remember{mutableStateOf(card.title.isBlank())}
    var view by remember{mutableStateOf<WebView?>(null)}
    if(card.title.isNotBlank())TextButton(onClick={expanded=!expanded}){Text(card.title)}
    if(expanded)AndroidView(modifier=Modifier.fillMaxWidth().height(height.dp),factory={c->
        WebView(c).apply{
            settings.javaScriptEnabled=true
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            webViewClient=object:WebViewClient(){
                override fun onPageFinished(v:WebView,url:String){v.evaluateJavascript("update("+latest+")",null)}
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=true
                override fun onRenderProcessGone(v:WebView,detail:android.webkit.RenderProcessGoneDetail):Boolean{expanded=false;return true}
            }
            webChromeClient=object:WebChromeClient(){
                override fun onConsoleMessage(msg:ConsoleMessage):Boolean{
                    if(msg.message().startsWith("kivotos-floor-height:"))msg.message().substringAfter(':').toDoubleOrNull()?.takeIf{it.isFinite()}?.let{height=it.toInt().coerceIn(36,480)}
                    return true
                }
            }
            view=this;loadDataWithBaseURL("https://card-floor.invalid/",page,"text/html","UTF-8",null)
        }
    },onRelease={(it.parent as? android.view.ViewGroup)?.removeView(it);it.destroy();view=null},update={})
    LaunchedEffect(view,content){view?.evaluateJavascript("typeof update==='function' && update("+content+")",null)}
}

internal fun installedFloor(text:String,source:String):Boolean{
    if(source.isBlank()||text.isEmpty())return false
    val data=runCatching{JSONObject(source)}.getOrNull()?.let{it.optJSONObject("data")?:it}?:return false
    if(data.optString("first_mes")==text)return true
    val rows=data.optJSONArray("alternate_greetings")?:return false
    return (0 until rows.length()).any{rows.optString(it)==text}
}
