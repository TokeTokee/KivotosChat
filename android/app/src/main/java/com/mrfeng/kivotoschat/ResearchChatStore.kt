package com.mrfeng.kivotoschat

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import org.json.JSONArray
import java.io.File

internal class ResearchChatStore(context:Context){
    private val file=AtomicFile(File(context.filesDir,"research-chat-runs-v1.json"))
    var problem:String?=null
        private set
    private var records:List<JSONObject> = runCatching{
        if(!file.baseFile.exists())emptyList()else{
            require(file.baseFile.length()<=8_000_000)
            val a=JSONArray(file.readFully().toString(Charsets.UTF_8));require(a.length()<=80)
            (0 until a.length()).map{a.getJSONObject(it)}
        }
    }.getOrElse{problem="聊天研读管理记录无法读取，原文件已保留，不会覆盖。可从原消息复制编号到资料工作台只读查询。";emptyList()}
    fun load()=records.map{JSONObject(it.toString())}
    fun save(rows:List<JSONObject>){
        check(problem==null){problem.orEmpty()}
        require(rows.size<=80)
        val bytes=JSONArray(rows).toString().toByteArray(Charsets.UTF_8);require(bytes.size<=8_000_000){"本机研读记录空间已满，请先导出并清理已结束记录。"}
        val out=file.startWrite();try{out.write(bytes);file.finishWrite(out);records=rows.map{JSONObject(it.toString())}}catch(e:Exception){file.failWrite(out);throw e}
    }
    private val sources=context.getSharedPreferences("research-chat-sources-v1",Context.MODE_PRIVATE)
    private fun key(owner:String,scope:String)=scope+":"+owner
    fun files(owner:String,scope:String)=runCatching{JSONArray(sources.getString(key(owner,scope),"[]"))}.getOrDefault(JSONArray())
    fun saveFiles(owner:String,scope:String,files:JSONArray){nativeSetRequest(files,"");check(sources.edit().putString(key(owner,scope),files.toString()).commit()){"资料副本保存失败"}}
    fun clearFiles(owner:String,scope:String){check(sources.edit().remove(key(owner,scope)).commit())}
}
