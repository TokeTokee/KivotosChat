package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun ConversationExportDialog(vm:ChatViewModel,owner:String,name:String,message:ChatMessage,preferred:String="",close:()->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val tables=remember(message.text){replyTables(message.text)}
    val recipes=remember{DeliveryRecipes(context)}
    val preset=remember(owner,preferred){if(preferred.startsWith("recipe:"))recipes.rows(owner).firstOrNull{it.name==preferred.removePrefix("recipe:")}else null}
    var formats by remember(message.id,preferred){mutableStateOf(preset?.formats ?: if(preferred.startsWith("formats:"))preferred.removePrefix("formats:").split(',').filter{it in deliveryFormats}.toSet()else when(preferred){
        "word","xlsx","pptx","md","csv"->setOf(preferred)
        "bundle"->if(tables.isEmpty())setOf("word","pptx","md")else deliveryFormats.keys.toSet()
        else->setOf("word","md")
    })}
    var totals by remember{mutableStateOf(preset?.totals ?: true)}
    var charts by remember{mutableStateOf(preset?.charts ?: true)}
    var title by remember(message.id){mutableStateOf(name+"的回复")}
    var recipeName by remember{mutableStateOf(preset?.name.orEmpty())}
    var notice by remember{mutableStateOf("")};var busy by remember{mutableStateOf(false)}
    fun build(){
        try{vm.startDelivery(owner,message,title,formats,totals,charts);close()}
        catch(e:Exception){notice=e.message.orEmpty()}
    }
    AlertDialog(onDismissRequest=close,title={Text("回复交付 · 一次制作多种文件")},text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text("使用这条已收到的正文，在手机本地生成文件，不再请求模型。Excel保留多表、数字与可选合计；Word／Excel／PPT可加入真实数据图表。原图片附件仍从原产物入口保存。",style=MaterialTheme.typography.bodySmall)
        Text(message.text.take(220),maxLines=4,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(title,{title=it.take(80)},label={Text("交付标题／文件名")},enabled=!busy,modifier=Modifier.fillMaxWidth())
        deliveryFormats.forEach{(key,label)->Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Checkbox(key in formats,{formats=if(it)formats+key else formats-key},enabled=!busy)
            Text(label+if(key in setOf("xlsx","csv")&&tables.isEmpty())"（需要Markdown表格）"else"")
        }}
        if("xlsx" in formats)Row{Checkbox(totals,{totals=it},enabled=!busy);Text("给完整数值列添加合计公式",Modifier.padding(top=10.dp))}
        if(formats.any{it in setOf("word","xlsx","pptx")})Row{Checkbox(charts,{charts=it},enabled=!busy);Text("根据数值表加入可编辑柱状图",Modifier.padding(top=10.dp))}
        if(charts&&tables.isNotEmpty())Text("可绘制${deliveryChartPlans(tables).size}/${tables.size}张表；需分类列＋完整数值列，每图最多50类；不合适的表仍完整保留，不猜测或截取数据。",style=MaterialTheme.typography.bodySmall)
        if(tables.isNotEmpty())Text("发现${tables.size}张表格，共${tables.sumOf{it.rows.size}}行；Excel逐表建工作表，CSV逐表输出。",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(recipeName,{recipeName=it.take(80)},label={Text("预设名称，例如周报（可留空）")},enabled=!busy,modifier=Modifier.fillMaxWidth())
        TextButton(enabled=!busy&&recipeName.isNotBlank()&&formats.isNotEmpty(),onClick={recipes.save(owner,DeliveryRecipe(name=recipeName.trim(),formats=formats,totals=totals,charts=charts));notice="已保存预设：${recipeName.trim()}。以后可在聊天说：用交付预设：${recipeName.trim()}"}){Text("把格式选择保存为交付预设")}
        Text("制作后会保留本会话文件记录，可单独保存，也可一次保存ZIP交付包。预设只保存格式选项，不包含旧数据和授权。",style=MaterialTheme.typography.bodySmall)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth());if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!busy&&formats.isNotEmpty()&&title.isNotBlank(),onClick=::build){Text("开始制作并返回聊天")}},dismissButton={TextButton(onClick=close){Text("返回")}})
}

@Composable internal fun AttachmentQuickActions(vm:ChatViewModel,owner:String,mode:String){
    Row(Modifier.fillMaxWidth().horizontalScrollCompat(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        attachmentQuickActions.forEach{(label,prompt)->TextButton(onClick={vm.updateDraft(owner,mode,prompt)}){Text(label)}}
    }
}
@Composable private fun Modifier.horizontalScrollCompat()=this.then(Modifier.horizontalScroll(rememberScrollState()))
