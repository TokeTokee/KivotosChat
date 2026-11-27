package com.mrfeng.kivotoschat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun otherChatMode(mode:String)=if(mode=="dialogue")"story"else"dialogue"
internal fun shortModeLabel(mode:String)=if(mode=="story")"剧情"else"对话"
internal fun modeSwitchDescription(mode:String)="当前${shortModeLabel(mode)}模式，点击切换${shortModeLabel(otherChatMode(mode))}模式，长按选择模式"

/** Speech bubble / open book share one swap badge; remains sharp at any density. */
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun ModeSwitchButton(mode:String,enabled:Boolean=true,switch:()->Unit,choose:()->Unit){
    val primary=if(enabled)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha=.38f)
    val background=MaterialTheme.colorScheme.primaryContainer
    Column(Modifier.size(width=52.dp,height=56.dp).semantics{contentDescription=modeSwitchDescription(mode)}
        .combinedClickable(enabled=enabled,role=Role.Button,onClickLabel="切换为${shortModeLabel(otherChatMode(mode))}模式",onLongClickLabel="选择交流模式",onClick=switch,onLongClick=choose),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
        Canvas(Modifier.size(29.dp)){
            val u=size.width/30f;val stroke=Stroke(1.65f*u)
            if(mode=="story"){
                val book=Path().apply{
                    moveTo(14*u,6*u);cubicTo(10*u,3*u,5*u,3*u,2*u,4*u);lineTo(2*u,22*u);cubicTo(6*u,21*u,11*u,22*u,14*u,24*u)
                    cubicTo(18*u,21*u,22*u,21*u,26*u,22*u);lineTo(26*u,4*u);cubicTo(22*u,3*u,18*u,3*u,14*u,6*u);lineTo(14*u,24*u)
                };drawPath(book,primary,style=stroke)
                drawLine(primary,Offset(5*u,9*u),Offset(10*u,10*u),u);drawLine(primary,Offset(5*u,13*u),Offset(10*u,14*u),u)
            }else{
                drawRoundRect(primary,Offset(2*u,4*u),Size(24*u,17*u),CornerRadius(5*u),style=stroke)
                val tail=Path().apply{moveTo(7*u,21*u);lineTo(5*u,26*u);lineTo(13*u,21*u)};drawPath(tail,primary,style=stroke)
                for(i in 0..2)drawCircle(primary,1.1f*u,Offset((8+i*6)*u,12*u))
            }
            drawCircle(background,6.7f*u,Offset(24*u,24*u))
            drawLine(primary,Offset(19*u,22*u),Offset(28*u,22*u),1.3f*u)
            drawLine(primary,Offset(26*u,20*u),Offset(28*u,22*u),1.3f*u)
            drawLine(primary,Offset(19*u,26*u),Offset(28*u,26*u),1.3f*u)
            drawLine(primary,Offset(19*u,26*u),Offset(21*u,28*u),1.3f*u)
        }
        Text(shortModeLabel(mode),fontSize=10.sp,lineHeight=12.sp,color=primary)
    }
}

@Composable internal fun ModePickerDialog(mode:String,select:(String)->Unit,close:()->Unit){
    AlertDialog(onDismissRequest=close,title={Text("选择交流模式")},text={Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        Text("单击顶部图标可直接切换；长按打开这里。两种模式分别保留草稿和消息，角色设定与记忆沿用原规则。")
        listOf("dialogue" to "模拟用手机发消息。","story" to "当面闲聊、见面和其他线下互动。").forEach{(key,description)->
            OutlinedCard(onClick={select(key)},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp),colors=CardDefaults.outlinedCardColors(containerColor=if(mode==key)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)){
                Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically){
                    RadioButton(selected=mode==key,onClick=null)
                    Column{Text(shortModeLabel(key)+if(mode==key)" · 当前"else"",style=MaterialTheme.typography.titleMedium);Text(description,style=MaterialTheme.typography.bodySmall)}
                }
            }
        }
    }},confirmButton={TextButton(onClick=close){Text("关闭")}})
}
