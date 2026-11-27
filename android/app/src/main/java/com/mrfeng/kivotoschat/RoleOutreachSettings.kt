package com.mrfeng.kivotoschat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import android.os.SystemClock
import kotlinx.coroutines.delay

@Composable
internal fun RoleOutreachSettings(vm:ChatViewModel,owner:String,close:()->Unit) {
    val c=vm.conversations.firstOrNull{it.id==owner} ?: return
    var page by rememberSaveable(owner){mutableStateOf("hub")}
    val elapsed by produceState(SystemClock.elapsedRealtime()) {
        while (true) { delay(1000); value = SystemClock.elapsedRealtime() }
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){allowed->if(!allowed)vm.error="通知未获允许，消息仍会保存在应用中。"}
    when(page) {
        "online"->key(vm.followsOutreachDefault(owner,true)) {
            OnlineOutreachDialog(vm.onlineOutreachSettings(owner),{page="hub"},
                onSave={vm.saveOnlineOutreach(owner,it);page="hub"}, followsDefault=vm.followsOutreachDefault(owner,true),
                onFollowChanged={vm.changeOutreachDefault(owner,true,it)})
        }
        "offline"->key(vm.followsOutreachDefault(owner,false)) { OutreachDialog(vm.outreachSettings(owner),vm.outreachStatus(owner),
            onDismiss={page="hub"},onSave={vm.saveOutreach(owner,it);page="hub";if(it.enabled&&it.background&&android.os.Build.VERSION.SDK_INT>=33)permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)},
            onReset={vm.resetOutreachQuota(owner,it)},statusProvider={vm.outreachStatus(owner)},topics={focus,mode->vm.previewOutreachTopics(owner,focus,mode)},
            followsDefault=vm.followsOutreachDefault(owner,false),onFollowChanged={vm.changeOutreachDefault(owner,false,it)}) }
        else->OutreachModeHubDialog(c.name,vm.onlineOutreachStatus(owner, elapsed),vm.outreachStatus(owner),{page="online"},{page="offline"},close)
    }
}
