package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun StoryProgressPanel(vm:ChatViewModel,owner:String){
    vm.lifeRevision
    val jobs=vm.lifeRows().filter{it.optString("owner")==owner&&lifeLane(it.optString("kind"))=="story"}
    val j=jobs.lastOrNull{it.optString("state") !in setOf("done","cancelled")} ?: return
    if (!vm.showGenerationControls) {
        if (!lifeNeedsPolling(j)) Text("剧情推进未完成", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall)
        return
    }
    var expanded by remember(j.optString("id")){mutableStateOf(true)}
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)){
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            TextButton(onClick={expanded=!expanded}){Text(lifeProgressText(j).lineSequence().first())}
            if(expanded){
                if(lifeNeedsPolling(j))LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(j.optString("error").ifBlank{"正在按原编号处理，可以离开此页。再次点击推进会核对这一条。"},style=MaterialTheme.typography.bodySmall)
                if(j.optInt("apiAttempts")>0)Text("接口请求 ${j.optInt("apiAttempts")} 次 · 空正文重试 ${j.optInt("emptyRetries")}/3",style=MaterialTheme.typography.bodySmall)
                Row{
                    TextButton(enabled=!vm.busy&&lifeNeedsPolling(j),onClick={vm.checkLifeNow(j.getString("id"))}){Text("核对原结果")}
                    if(j.optString("state") in setOf("new","waiting","unknown"))TextButton(enabled=!vm.busy,onClick={vm.endLifeWaiting(j.getString("id"))}){Text("结束等待")}
                }
                if(j.optString("state")=="unknown"&&j.optString("backend")=="api"&&j.optString("raw").isBlank())Text("原API未返回正文，无法只读找回。可结束这条等待，再决定是否重新推进；这不会撤销已经提交的原请求。",style=MaterialTheme.typography.bodySmall)
                if(j.optString("state") in setOf("failed","conflict"))Text("这条已结束，不再阻止新剧情。原草稿与错误保留在个人资料的剧情记录中。",style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
