package com.mrfeng.kivotoschat

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun WifiSyncBadge(vm: ChatViewModel) {
    val wifi=vm.wifiSyncUntil
    val relay=vm.relaySyncUntil
    var now by remember(wifi,relay){mutableLongStateOf(SystemClock.elapsedRealtime())}
    LaunchedEffect(wifi,relay){
        for(until in listOf(wifi,relay).distinct().sorted()){
            delay((until-SystemClock.elapsedRealtime()).coerceAtLeast(0))
            now=SystemClock.elapsedRealtime()
        }
    }
    val label=when{wifi>now&&relay>now->"WiFi+服务器";wifi>now->"WiFi";relay>now->"服务器";else->""}
    if(label.isNotEmpty()&&vm.foreground&&!vm.deviceSyncSettings.paused&&vm.deviceSyncSettings.tier>=2){
        androidx.compose.foundation.layout.Column(horizontalAlignment=androidx.compose.ui.Alignment.CenterHorizontally){
        val color = MaterialTheme.colorScheme.primary
        Canvas(Modifier.padding(horizontal = 3.dp).size(18.dp).semantics { contentDescription = label+" 同步已连接" }) {
            val w = size.width
            val cy = w * .82f
            for (r in listOf(.58f, .36f)) {
                drawArc(color, 225f, 90f, false, Offset(w * (.5f-r), cy-w*r), Size(w*r*2,w*r*2), style=Stroke(w*.087f,cap=StrokeCap.Round))
            }
            drawCircle(color, w*.075f, Offset(w*.5f,cy))
        }
        androidx.compose.material3.Text(label,style=MaterialTheme.typography.labelSmall,maxLines=1)
        }
    }
}
