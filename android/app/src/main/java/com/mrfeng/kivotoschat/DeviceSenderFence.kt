package com.mrfeng.kivotoschat
import android.content.Context
import android.content.SharedPreferences

internal object DeviceSenderFence {
    private var prefs:SharedPreferences?=null
    @Synchronized fun open(context:Context){prefs=context.getSharedPreferences("device-sender-fence",0)}
    fun resolve(r:Conversation):Conversation{
        val v=prefs?.getString(r.id,null)?.split(':',limit=2)?:return r
        val epoch=v.firstOrNull()?.toLongOrNull()?:return r;val owner=v.getOrNull(1)?:return r
        return if(epoch>r.senderEpoch||(epoch==r.senderEpoch&&epoch>0&&owner>r.senderOwner))r.copy(senderOwner=owner,senderEpoch=epoch)else r
    }
    @Synchronized fun reconcile(rows:List<Conversation>):List<Conversation>{
        val store=prefs?:return rows;val edit=store.edit();var changed=false
        val result=rows.map{r->val next=resolve(r)
            if(next.senderEpoch in 1..9007199254740991L&&(next.senderOwner=="phone"||Regex("[0-9a-f]{12}").matches(next.senderOwner))){
                val v=next.senderEpoch.toString()+":"+next.senderOwner
                if(store.getString(next.id,null)!=v){edit.putString(next.id,v);changed=true}
            };next}
        if(changed)check(edit.commit()){"发送权保存失败，请重试。"}
        return result
    }
}

