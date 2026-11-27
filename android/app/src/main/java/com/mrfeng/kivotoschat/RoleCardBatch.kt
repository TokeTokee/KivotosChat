package com.mrfeng.kivotoschat

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

internal class CardDraft(val fileName:String,val card:CharacterCard,private val source:File){
    var avatar:File?=null
    var bio by mutableStateOf(runCatching{(org.json.JSONObject(source.readText()).optJSONObject("data")?.optJSONObject("extensions")?.opt("signature") as? String).orEmpty().take(1200)}.getOrDefault(""))
    var name by mutableStateOf(card.name)
    var persona by mutableStateOf(card.persona)
    var greeting by mutableStateOf(card.greeting)
    val valid get()=name.isNotBlank() && name.length<=100 && persona.length<=30000 && greeting.length<=8000
    fun conversation(mode:String):Conversation{
        val first=if(greeting.isBlank())emptyList() else listOf(ChatMessage(text=renderCardText(greeting.trim(),name.trim()),mine=false,mode=mode))
        return Conversation(contactCard=ContactCard(introduction=bio),name=name.trim(),persona=persona.trim(),greeting=greeting.trim(),mode=mode,messages=first,sourceCardJson=source.readText())
    }
}

internal class RoleCardBatch:ViewModel(){
    val pages=mutableStateListOf<CardDraft>()
    var index by mutableIntStateOf(0);private set
    var active by mutableStateOf(false);private set
    var loading by mutableStateOf("");private set
    var saving by mutableStateOf(false);private set
    var issues by mutableStateOf(listOf<String>());private set
    var problem by mutableStateOf("");private set
    private lateinit var application:Context
    private var world=""
    private var mode="dialogue"
    private var dir:File?=null
    private var job:Job?=null

    fun start(context:Context,uris:List<Uri>,worldId:String,lane:String){
        if(active||uris.isEmpty())return
        val app=context.applicationContext
        application=app
        active=true;world=worldId;mode=lane;index=0;problem="";issues=emptyList()
        val folder=File(app.cacheDir,"role-import-"+UUID.randomUUID())
        dir=folder
        job=viewModelScope.launch{
            try{
                val errors=mutableListOf<String>()
                withContext(Dispatchers.IO){check(folder.mkdir()){"无法建立导入缓存"}}
                for((i,uri) in uris.withIndex()){
                    loading="正在解析角色卡（"+(i+1)+" / "+uris.size+"）"
                    var label=uri.lastPathSegment?:"第 "+(i+1)+" 张"
                    try{
                        val prepared=withContext(Dispatchers.IO){
                            label=runCatching{app.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0) else null}}.getOrNull()?:label
                            requireNotNull(app.contentResolver.openInputStream(uri)).use{
                                if(label.endsWith(".zip",true))readCardArchive(it,folder,errors)
                                else listOf(makeCardDraft(label,readBounded(it,MAX_CARD_FILE_BYTES),folder))
                            }
                        }
                        pages.addAll(prepared)
                    }catch(e:CancellationException){throw e}catch(e:Exception){errors+="$label · "+(e.message?:"读取失败")}
                }
                issues=errors
            }catch(e:CancellationException){throw e}catch(e:Exception){problem=e.message?:"读取失败"}
            finally{if(dir===folder)loading="" else folder.deleteRecursively()}
        }
    }
    fun page(n:Int){if(n in pages.indices && !saving){index=n;problem=""}}
    fun remove(){if(!saving && index in pages.indices){pages.removeAt(index);if(pages.isEmpty())cancel() else page(index.coerceAtMost(pages.lastIndex))}}
    fun cancel(){
        if(saving)return
        val folder=dir
        dir=null
        val reading=job
        if(reading?.isActive==true)reading.cancel() else folder?.deleteRecursively()
        pages.clear();index=0;active=false;loading="";issues=emptyList();problem=""
    }
    fun submit(save:suspend (String,List<Conversation>)->Unit,done:(Int,String)->Unit){
        if(saving||loading.isNotEmpty()||pages.isEmpty())return
        val invalid=pages.indexOfFirst{!it.valid}
        if(invalid>=0){page(invalid);problem="请检查此页名称、设定和开场白的长度。";return}
        saving=true
        viewModelScope.launch{
            try{
                val drafts=pages.toList()
                val rooms=withContext(Dispatchers.IO){drafts.map{draft->val room=draft.conversation(mode);draft.avatar?.let{room.copy(avatarId=StickerStore(application).add(Uri.fromFile(it),"角色头像",false).id)}?:room}}
                save(world,rooms)
                saving=false;cancel();done(rooms.size,rooms.first().id)
            }catch(e:CancellationException){throw e}catch(e:Exception){problem=e.message?:"保存失败，请重试"}finally{saving=false}
        }
    }
    override fun onCleared(){saving=false;cancel();super.onCleared()}
}
