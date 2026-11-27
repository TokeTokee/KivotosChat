package com.mrfeng.kivotoschat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

private tailrec fun Context.stageActivity():Activity?=when(this){
    is Activity->this
    is ContextWrapper->baseContext.stageActivity()
    else->null
}
@Composable
internal fun StageLandscape(expanded:Boolean){
    val view=LocalView.current
    DisposableEffect(expanded,view){
        if(!expanded)return@DisposableEffect onDispose{}
        val activity=view.context.stageActivity()
        val old=activity?.requestedOrientation
        val window=(view.parent as? DialogWindowProvider)?.window
        val restore=listOfNotNull(activity?.window,window).distinct().map{target->
            val decor=target.decorView
            val bars=WindowCompat.getInsetsController(target,decor)
            val insets=androidx.core.view.ViewCompat.getRootWindowInsets(decor)
            val status=insets?.isVisible(WindowInsetsCompat.Type.statusBars())!=false
            val nav=insets?.isVisible(WindowInsetsCompat.Type.navigationBars())!=false
            val behavior=bars.systemBarsBehavior
            val oldCutout=if(android.os.Build.VERSION.SDK_INT>=28)target.attributes.layoutInDisplayCutoutMode else null
            if(android.os.Build.VERSION.SDK_INT>=28)target.attributes=target.attributes.apply{
                layoutInDisplayCutoutMode=if(android.os.Build.VERSION.SDK_INT>=30)
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            bars.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            val reset:()->Unit={
                if(oldCutout!=null && android.os.Build.VERSION.SDK_INT>=28)target.attributes=target.attributes.apply{layoutInDisplayCutoutMode=oldCutout}
                if(status)bars.show(WindowInsetsCompat.Type.statusBars())
                if(nav)bars.show(WindowInsetsCompat.Type.navigationBars())
                bars.systemBarsBehavior=behavior
            }
            reset
        }
        activity?.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose{
            restore.asReversed().forEach{it()}
            if(old!=null)activity.requestedOrientation=old
        }
    }
}
@Composable
private fun FilmKey(text:String,label:String=text,yellow:Boolean=false,enabled:Boolean=true,click:()->Unit){
    Box(Modifier.clip(RoundedCornerShape(3.dp)).background(if(yellow)Color(0xffffdf63) else Color(0xfff3f8fa))
        .semantics{contentDescription=label}.clickable(enabled=enabled,onClick=click).padding(horizontal=10.dp,vertical=5.dp)){
        Text(text,color=Color(0xff20364a),fontSize=12.sp,lineHeight=15.sp,fontWeight=FontWeight.Bold)
    }
}
@Composable
internal fun BoxScope.StageCinemaOverlay(frame:StageFrame?,phase:String,choices:List<String>,enabled:Boolean,expanded:Boolean,
    size:Int,auto:Boolean,showAuto:Boolean,canAuto:Boolean,status:String,advance:()->Unit,choose:(String)->Unit,
    toggleFull:()->Unit,toggleAuto:()->Unit,log:()->Unit,edit:()->Unit,visibleEnd:(()->Int)?=null,fullyShown:Boolean=true,latest:(()->Unit)?=null,
    review:(()->Unit)?=null,speak:(()->Unit)?=null,fallback:Boolean=false,continueWithoutReply:()->Unit={}){
    val ink=Color(0xff142b40)
    val ribbon=remember{androidx.compose.foundation.shape.GenericShape{bounds,_->
        val bevel=bounds.height*.28f
        moveTo(bevel,0f);lineTo(bounds.width,0f);lineTo(bounds.width-bevel,bounds.height);lineTo(0f,bounds.height);close()
    }}
    BoxWithConstraints(Modifier.matchParentSize()){
        val width=maxWidth
        val height=maxHeight
        val font=(width.value*.023f).coerceIn(12f,23f)*(1f+(size-1)*.13f)
        val gutter=width*.075f
        Spacer(Modifier.matchParentSize().clickable(interactionSource=remember { androidx.compose.foundation.interaction.MutableInteractionSource() },indication=null,enabled=enabled,onClickLabel="继续演出",onClick=advance))
        if(frame!=null){
            val text=if(phase=="narration")frame.narration else frame.line
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .heightIn(min=height*.30f,max=height*.44f)
                .background(Brush.verticalGradient(listOf(Color(0x33132134),Color(0xe3112235),Color(0xfa0a1929))))
                .clickable(interactionSource=remember { androidx.compose.foundation.interaction.MutableInteractionSource() },indication=null,enabled=enabled,onClickLabel="点台词继续",onClick=advance)
                .padding(start=gutter,end=maxOf(gutter,43.dp),top=height*.026f,bottom=height*.028f)){
                if(phase!="narration"){
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text(frame.speaker,color=Color.White,fontSize=(font*1.06f).sp,lineHeight=(font*1.18f).sp,fontWeight=FontWeight.Bold)
                    }
                    HorizontalDivider(Modifier.padding(vertical=height*.008f),color=Color(0x8088bfda))
                }
                key(text){StageRevealingText(text,visibleEnd,font.sp)}
            }
        }else Box(Modifier.align(Alignment.Center)){FilmKey(if(enabled)"开始演出" else "准备中…"){if(enabled)advance()}}
        if(phase=="choice" && (choices.isNotEmpty() || fallback)){
            Box(Modifier.matchParentSize().background(Color(0x55172940)).clickable(interactionSource=remember{androidx.compose.foundation.interaction.MutableInteractionSource()},indication=null){})
            Column(Modifier.align(Alignment.Center).fillMaxWidth(.68f).heightIn(max=height*.68f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(height*.027f)){
                val labels=if(fallback)listOf("听下去","自己回答…") else choices
                labels.forEachIndexed{i,line->
                    Box(Modifier.fillMaxWidth().heightIn(min=maxOf(height*.10f,36.dp)).clip(ribbon)
                        .background(Brush.horizontalGradient(listOf(Color(0xff91d9ef),Color(0xffe4f4fa),Color.White,Color(0xffd2eaf4))))
                        .clickable(enabled=enabled){if(!fallback)choose(line) else if(i==0)continueWithoutReply() else speak?.invoke()}.padding(horizontal=16.dp,vertical=4.dp),contentAlignment=Alignment.Center){
                        Text(line,color=ink,fontSize=font.sp,lineHeight=(font*1.25f).sp,fontWeight=FontWeight.Medium,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
    }
    val hudInsets=if(expanded)Modifier.windowInsetsPadding(WindowInsets.displayCutout) else Modifier
    if(review!=null)Box(Modifier.align(Alignment.TopStart).then(hudInsets).padding(6.dp)){
        Column{
            FilmKey("❮ 回顾","剧情回顾",click=review)
            if(latest!=null)FilmKey("回到最新",click=latest)
        }
    }
    if(speak!=null)Box(Modifier.align(Alignment.CenterEnd).then(hudInsets).padding(end=6.dp)){
        FilmKey("✎","自己发言",click=speak)
    }
    Row(Modifier.align(Alignment.TopEnd).then(hudInsets).padding(6.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        if(showAuto)FilmKey(if(auto)"暂停" else "自动",yellow=true,enabled=canAuto||auto,click=toggleAuto)
        FilmKey("场记",click=log)
        FilmKey("⋯","自定义回答或剧情建议",click=edit)
    }
    Row(Modifier.align(Alignment.BottomEnd).then(hudInsets).padding(5.dp),verticalAlignment=Alignment.CenterVertically){
        Text(when{!fullyShown->"…";phase=="line" && (choices.isNotEmpty() || fallback)->"选择回应 ▸";else->"▾"},color=Color(0xff73dceb),fontSize=12.sp)
        FilmKey(if(expanded)"⤡" else "⤢",if(expanded)"退出全屏" else "全屏播放",click=toggleFull)
    }
    if(expanded && status.isNotBlank() && (frame==null || status!="正在准备下一幕…"))Text(status,Modifier.align(Alignment.TopCenter).padding(top=6.dp)
        .background(ink).padding(5.dp),color=Color.White,fontSize=12.sp)
}

// Shape and wrap the complete passage once. Only the painted range changes on each tick.
@Composable
private fun StageRevealingText(passage:String, visibleEnd:(()->Int)?, fontSize:TextUnit) {
    var layout by remember(passage){mutableStateOf<TextLayoutResult?>(null)}
    val scroll=rememberScrollState()
    Text(passage, Modifier.verticalScroll(scroll).clearAndSetSemantics {
        text=AnnotatedString(passage.take(visibleEnd?.invoke() ?: passage.length))
    }.drawWithContent {
        val end=(visibleEnd?.invoke() ?: passage.length).coerceIn(0,passage.length)
        if(end==passage.length)drawContent()
        else if(end>0)layout?.let{measured->
            clipPath(measured.getPathForRange(0,end)){this@drawWithContent.drawContent()}
        }
    }, color=Color.White,fontSize=fontSize,lineHeight=fontSize*1.34f,onTextLayout={layout=it})
}
