package com.mrfeng.kivotoschat

import android.os.Build
import android.widget.NumberPicker
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

internal fun contactTimeLabel(minutes:Int):String {
    require(minutes in 0..1439)
    return "%02d.%02d".format(java.util.Locale.ROOT,minutes/60,minutes%60)
}
internal fun contactWindowContains(now:Int,start:Int,end:Int):Boolean {
    require(now in 0..1439 && start in 0..1439 && end in 0..1439 && start!=end)
    return if(start<end)now>=start && now<end else now>=start || now<end
}
internal fun outreachWindow(settings:OutreachSettings,hour:Int,minute:Int=0)=contactWindowContains(hour*60+minute,settings.startHour*60+settings.startMinute,settings.endHour*60+settings.endMinute)

internal val outreachZone: java.time.ZoneId = java.time.ZoneId.of("Asia/Shanghai")

internal fun nextOutreachWindow(settings: OutreachSettings, earliest: Long): Long {
    val at = java.time.Instant.ofEpochMilli(earliest).atZone(outreachZone)
    if (outreachWindow(settings, at.hour, at.minute)) return earliest
    val opens = at.toLocalDate().atTime(settings.startHour, settings.startMinute).atZone(outreachZone)
    return (if (at.isBefore(opens)) opens else opens.plusDays(1)).toInstant().toEpochMilli()
}

@Composable
internal fun ContactTimeRange(start:Int,end:Int,busy:Boolean,onStart:(Int)->Unit,onEnd:(Int)->Unit) {
    var selecting by remember {mutableStateOf<String?>(null)}
    Text("允许联系：${contactTimeLabel(start)}–${contactTimeLabel(end)}（北京时间${if(start>end)"，次日结束" else ""}）",style=MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled=!busy,onClick={selecting="start"}){Text("开始 ${contactTimeLabel(start)}")}
        OutlinedButton(enabled=!busy,onClick={selecting="end"}){Text("结束 ${contactTimeLabel(end)}")}
    }
    Text("点开始或结束后，上下滑动小时和分钟。结束时间不包含在联系时段内。",style=MaterialTheme.typography.bodySmall)
    selecting?.let {target->
        val initial=if(target=="start")start else end
        var hour by remember(target){mutableStateOf(initial/60)}
        var minute by remember(target){mutableStateOf(initial%60)}
        val color=MaterialTheme.colorScheme.onSurface.toArgb()
        AlertDialog(onDismissRequest={selecting=null},title={Text(if(target=="start")"选择开始时间" else "选择结束时间")},text={
            Column {
                Text(contactTimeLabel(hour*60+minute),style=MaterialTheme.typography.headlineMedium)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    AndroidView(factory={context->NumberPicker(context).apply {minValue=0;maxValue=23;value=hour;wrapSelectorWheel=true;setFormatter {"%02d".format(it)};if(Build.VERSION.SDK_INT>=29)setTextColor(color);setOnValueChangedListener {_,_,v->hour=v}}},update={if(it.value!=hour)it.value=hour},modifier=Modifier.width(85.dp).height(160.dp))
                    Text("时",Modifier.padding(top=65.dp))
                    AndroidView(factory={context->NumberPicker(context).apply {minValue=0;maxValue=59;value=minute;wrapSelectorWheel=true;setFormatter {"%02d".format(it)};if(Build.VERSION.SDK_INT>=29)setTextColor(color);setOnValueChangedListener {_,_,v->minute=v}}},update={if(it.value!=minute)it.value=minute},modifier=Modifier.width(85.dp).height(160.dp))
                    Text("分",Modifier.padding(top=65.dp))
                }
                if(hour*60+minute==(if(target=="start")end else start))Text("开始和结束不能相同。",color=MaterialTheme.colorScheme.error)
            }
        },confirmButton={TextButton(enabled=hour*60+minute!=(if(target=="start")end else start),onClick={if(target=="start")onStart(hour*60+minute) else onEnd(hour*60+minute);selecting=null}){Text("确定")}},dismissButton={TextButton(onClick={selecting=null}){Text("取消")}})
    }
}
