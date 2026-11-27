package com.mrfeng.kivotoschat

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NativeCardFloorTest {
    private fun browser(view:View):WebView? {
        if(view is WebView)return view
        if(view is ViewGroup)for(i in 0 until view.childCount)browser(view.getChildAt(i))?.let{return it}
        return null
    }
    @Test fun interactiveFloorKeepsControlsAcrossThemeAndCandidateChange(){
        val src="""<html><body><button id="bag" onclick="this.dataset.open='yes'">背包</button><span>金币 12</span><script>
        const nonce=Math.random().toString();
        addEventListener('message',e=>{if(e.data==='probe'){bag.click();parent.postMessage({probe:[nonce,document.querySelector('span').textContent,bag.dataset.open,document.documentElement.style.colorScheme,typeof TavernHelper]},'*')}});
        </script></body></html>"""
        var html by mutableStateOf(src)
        var dark by mutableStateOf(false)
        ActivityScenario.launch(ComponentActivity::class.java).use{screen->
            screen.onActivity{it.setContent{MaterialTheme(colorScheme=if(dark)darkColorScheme() else lightColorScheme()){
                RichCardFloor(CardFloor("floor","",html,"render_after"))
            }}}
            fun read(js:String):String{
                val latch=CountDownLatch(1);var out=""
                screen.onActivity{val v=browser(it.window.decorView);if(v==null)latch.countDown() else v.evaluateJavascript(js){result->out=result;latch.countDown()}}
                check(latch.await(2,TimeUnit.SECONDS));return out
            }
            fun probe(text:String,theme:String):String{
                val until=SystemClock.uptimeMillis()+12000
                while(SystemClock.uptimeMillis()<until){
                    val v=read("""(function(){if(!window.observing){window.observing=true;addEventListener('message',e=>{if(e.data?.probe)window.probeResult=e.data.probe})}document.querySelector('iframe')?.contentWindow.postMessage('probe','*');return window.probeResult||null})()""")
                    if(v.contains(text)&&v.contains(theme)&&v.contains("undefined")&&v.contains("yes"))return org.json.JSONArray(v).getString(0)
                    SystemClock.sleep(75)
                }
                error("状态栏未呈现 "+text+" / "+theme)
            }
            val session=probe("金币 12","light")
            screen.onActivity{html=src.replace("金币 12","金币 13");dark=true}
            assertEquals(session,probe("金币 13","dark"))
            screen.onActivity{html=html.replace("<body>","<body style='height:100vh'>")}
            val until=SystemClock.uptimeMillis()+10000
            while(SystemClock.uptimeMillis()<until && read("document.querySelector('iframe').style.height")!="\"320px\"")SystemClock.sleep(80)
            assertEquals("\"320px\"",read("document.querySelector('iframe').style.height"))
        }
    }
}
