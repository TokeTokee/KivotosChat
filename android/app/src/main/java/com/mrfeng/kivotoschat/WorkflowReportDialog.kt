package com.mrfeng.kivotoschat

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun reportFiles(value:JSONObject)=workflowFiles(value).filter{it.file.getString("name").substringAfterLast('.').lowercase() in setOf("png","jpg","jpeg","csv","txt","json","md","tsv")}
internal fun reportFingerprint(value:JSONObject)=value.getString("id")+":"+value.getString("state")+":"+reportFiles(value).joinToString("|"){"${it.step}:${it.jobId}:${it.file.getInt("idx")}:${it.file.getString("name")}:${it.file.getString("sha256")}:${it.file.getInt("size")}"}


internal suspend fun assembleWorkflowOfficeReport(config:ApiConfig,value:JSONObject,title:String="流程产物汇总报告"):Pair<ByteArray,String>{
    require(value.getString("state")=="complete"){"请先等整个流程完成。"}
    val selected=reportFiles(value); require(selected.isNotEmpty()){"没有可用于报告的产物。"}
    require(selected.sumOf{it.file.getLong("size")}<=8*1024*1024){"产物总计超过8MB。"}
    val parts=mutableListOf<WorkflowReportPart>()
    for(item in selected){
        val file=item.file
        val response=workshopRpc(config,JSONObject().put("action","artifact").put("id",item.jobId).put("idx",file.getInt("idx")))
        val bytes=workshopVerifiedBytes(response,file.getString("name"),file.getString("sha256"))
        val bounds=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
        if(file.getString("name").substringAfterLast('.').lowercase() in setOf("png","jpg","jpeg"))withContext(Dispatchers.IO){android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)}
        parts+=WorkflowReportPart(item.step,item.jobId,file.getString("name"),file.getString("sha256"),bytes,bounds.outWidth,bounds.outHeight)
    }
    val check=workshopRpc(config,JSONObject().put("action","workflow-list")).getJSONArray("workflows")
    val current=(0 until check.length()).map{check.getJSONObject(it)}.firstOrNull{it.getString("id")==value.getString("id")}
    require(current!=null&&reportFingerprint(current)==reportFingerprint(value)){"流程产物已变化，请刷新后重新核对。"}
    val bytes=withContext(Dispatchers.Default){workflowWordReport(value.getString("id"),title,parts)}
    return bytes to reportFingerprint(value)
}

internal suspend fun uploadWorkflowOfficeReport(config:ApiConfig,value:JSONObject,bytes:ByteArray,fingerprint:String):JSONObject{
    val name="流程报告-${value.getString("id").take(8)}.docx"
    val hash=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    val body=JSONObject().put("action","workflow-office-report").put("id",value.getString("id")).put("fingerprint",fingerprint).put("sha256",hash).put("name",name).put("data",android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP))
    return workshopRpc(config,body)
}

@Composable internal fun WorkflowReportDialog(vm:ChatViewModel,config:ApiConfig,value:JSONObject,close:()->Unit,saved:(String)->Unit){
    val context=LocalContext.current;val scope=rememberCoroutineScope();val source=companionSourceKey(config)
    val files=remember(value.toString()){reportFiles(value)}
    var chosen by remember{mutableStateOf(files.indices.toSet())}
    var title by remember{mutableStateOf("流程产物汇总报告")}
    var busy by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("")}
    var draft by remember{mutableStateOf<ByteArray?>(null)}
    val filename="流程报告-${value.getString("id").take(8)}.docx"
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")){uri->
        if(uri==null){busy=false;notice="已取消保存，生成的报告仍在本页，可再次保存。"}
        else scope.launch{try{
            val bytes=requireNotNull(draft)
            withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri)?.use{it.write(bytes)} ?: error("无法写入所选位置")}
            saved("已保存Word报告：$filename；共${chosen.size}份核验产物。")
        }catch(e:Exception){notice="保存失败："+e.message}finally{busy=false}}
    }
    AlertDialog(onDismissRequest={if(!busy)close()},title={Text("生成 Word 汇总报告")},text={Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState())){
        Text("在手机本地汇编所选产物，不额外调用模型。图片嵌入报告，CSV转成数据预览表，附原任务和SHA256。完整文件继续保留。")
        OutlinedTextField(title,{title=it.take(80);draft=null},label={Text("报告标题")},enabled=!busy)
        files.forEachIndexed{i,item->Row{Checkbox(i in chosen,{checked->chosen=if(checked)chosen+i else chosen-i;draft=null},enabled=!busy);Text("第${item.step}步 · ${item.file.getString("name")}",Modifier.padding(top=12.dp))}}
        Text("CSV显示前26行、前8列，每格最多160字；其他文本显示前6000字。正文不自动编造分析结论；报告里注明预览限制。",style=MaterialTheme.typography.bodySmall)
        if(notice.isNotBlank())Text(notice)
    }},confirmButton={TextButton(enabled=!busy&&chosen.isNotEmpty()&&title.isNotBlank(),onClick={busy=true;scope.launch{try{
        if(draft==null){
            require(companionSourceKey(vm.cloudConfig)==source){"服务器已变化，请回原连接生成报告。"}
            require(value.getString("state")=="complete"){"请先等整个流程完成。"}
            val selected=chosen.sorted().map{files[it]}
            require(selected.sumOf{it.file.getLong("size")}<=8*1024*1024){"所选产物总计超过8MB。"}
            val parts=mutableListOf<WorkflowReportPart>()
            for((index,item) in selected.withIndex()){
                notice="正在核验文件 ${index+1}/${selected.size}…"
                val file=item.file
                val response=workshopRpc(config,JSONObject().put("action","artifact").put("id",item.jobId).put("idx",file.getInt("idx")))
                val bytes=workshopVerifiedBytes(response,file.getString("name"),file.getString("sha256"))
                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                if(file.getString("name").substringAfterLast('.').lowercase() in setOf("png","jpg","jpeg"))withContext(Dispatchers.IO){BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)}
                parts+=WorkflowReportPart(item.step,item.jobId,file.getString("name"),file.getString("sha256"),bytes,bounds.outWidth,bounds.outHeight)
            }
            val check=workshopRpc(config,JSONObject().put("action","workflow-list")).getJSONArray("workflows")
            val current=(0 until check.length()).map{check.getJSONObject(it)}.firstOrNull{it.getString("id")==value.getString("id")}
            require(companionSourceKey(vm.cloudConfig)==source&&current!=null&&reportFingerprint(current)==reportFingerprint(value)){"流程产物已变化，请刷新后重新核对。"}
            notice="正在汇编Word报告…"
            draft=withContext(Dispatchers.Default){workflowWordReport(value.getString("id"),title,parts)}
        }
        export.launch(filename)
    }catch(e:CancellationException){throw e}catch(e:Exception){notice=e.message ?: "报告未生成";busy=false}}}){Text(if(busy)"处理中…"else if(draft==null)"生成并选择保存位置"else"保存已生成报告")}},dismissButton={TextButton(enabled=!busy,onClick=close){Text("返回产物")}})
}
