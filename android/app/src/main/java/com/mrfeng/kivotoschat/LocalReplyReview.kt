package com.mrfeng.kivotoschat

import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

@Composable internal fun LocalReplyReview(room:String?,settings:Boolean=false){
    val context=LocalContext.current
    val store=remember(context){OrdinaryReviewStore(context)}
    var revision by remember {mutableIntStateOf(0)}
    DisposableEffect(store,room){
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,key->
            if(key==null || !key.startsWith("rows:") || (room!=null && key==store.key(room)))revision++
        }
        store.prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {store.prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val rows=remember(revision,room){room?.let(store::rows).orEmpty()}
    if(!settings && rows.isEmpty())return
    val config=remember(revision){store.config()}
    var expanded by remember(room){mutableStateOf(false)}
    var detail by remember(room){mutableStateOf<String?>(null)}
    var export by remember{mutableStateOf("")}
    var issue by remember(room){mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        if(uri!=null){
            val payload=export
            scope.launch { issue=withContext(Dispatchers.IO){runCatching{
                requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use{it.write(payload)}
            }.exceptionOrNull()?.localizedMessage.orEmpty()} }
        }
        export=""
    }
    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)){
        Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(settings){
                Text("拒绝检测与自动重试",style=MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("命中拒绝短语时隔离记录并按设定次数自动重发",Modifier.weight(1f))
                    Switch(config.enabled,{store.prefs.edit().putBoolean("enabled",it).apply()})
                }
                Text("自动重试次数（0–5）",style=MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    (0..5).forEach{n->
                        FilterChip(selected=config.maxRetries==n,onClick={store.prefs.edit().putInt("max-retries",n).apply()},label={Text(if(n==0)"0 次" else "$n 次")})
                    }
                }
                var threshold by remember {mutableStateOf(config.minChars.toString())}
                OutlinedTextField(threshold,{v->if(v.isEmpty() || (v.toIntOrNull()?:-1) in 0..2000){threshold=v;store.prefs.edit().putInt("threshold",v.toIntOrNull()?:0).apply()}},Modifier.fillMaxWidth(),label={Text("短回复字数阈值（0–2000）")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true)
                var phrases by remember{mutableStateOf(config.phrases.joinToString("\n"))}
                OutlinedTextField(phrases,{phrases=it;store.prefs.edit().putString("phrases",it).apply()},Modifier.fillMaxWidth(),label={Text("识别短语（每行一条）")},maxLines=5)
                TextButton({phrases=defaultReviewPhrases.joinToString("\n");store.prefs.edit().remove("phrases").apply()}){Text("恢复默认短语")}
            }
            if(room!=null && rows.isNotEmpty()){
                TextButton({expanded=!expanded}){Text("本机会话拒绝记录 · "+rows.size)}
                if(expanded){
                    rows.asReversed().forEachIndexed{idx,row->
                        val key="${row.optLong("at")}:${row.optInt("attempt")}:$idx"
                        TextButton({detail=if(detail==key)null else key}){Text(row.optString("model")+" · 第 "+row.optInt("attempt",1)+" 次 · "+row.optString("matched"))}
                        if(detail==key){
                            Text(row.optString("text"))
                            TextButton({store.save(room,rows.filterNot{it===row})}){Text("删除这条",color=MaterialTheme.colorScheme.error)}
                        }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TextButton({export=JSONArray(rows).toString(2);picker.launch("会话拒绝记录.json")}){Text("导出 JSON")}
                        TextButton({store.save(room,emptyList())}){Text("清空记录",color=MaterialTheme.colorScheme.error)}
                    }
                }
            }
            if(issue.isNotEmpty())Text(issue,color=MaterialTheme.colorScheme.error)
        }
    }
}
