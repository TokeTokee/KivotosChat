package com.mrfeng.kivotoschat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Re-entering foreground starts a GET immediately; polling never sets the page's action busy flag. */
@Composable internal fun TaskPageAutoRefresh(key:Any?,foreground:Boolean,active:Boolean,refresh:suspend()->Unit,error:(Exception)->Unit){
    val query by rememberUpdatedState(refresh);val onError by rememberUpdatedState(error);val isActive by rememberUpdatedState(active)
    LaunchedEffect(key,foreground){
        if(!foreground)return@LaunchedEffect
        var failures=0;var first=true
        while(true){
            try{query();failures=0}catch(e:CancellationException){throw e}catch(e:Exception){failures++;onError(e)}
            delay(taskRefreshDelay(isActive||first,failures));first=false
        }
    }
}
@Composable internal fun TaskActivityBar(label:String,modifier:Modifier=Modifier){
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp),color=MaterialTheme.colorScheme.primary,trackColor=MaterialTheme.colorScheme.primary.copy(alpha=.13f))
    }
}
