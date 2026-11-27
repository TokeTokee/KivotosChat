package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject

internal data class StageOutfit(val name:String,val moods:Map<String,String>,val focusX:Float=.5f,val focusY:Float=.18f)
internal data class StagePreset(val key:String,val name:String,val outfits:List<StageOutfit>,val folder:File?)
internal data class StageMedia(val key:String,val name:String,val file:String,val kind:String,val tags:List<String>,val folder:File?)
internal data class StagePack(val id:String,val title:String,val people:List<StagePreset>,val shared:List<StageMedia>,val folder:File?,val edition:Int=1)
private val packId=Regex("[a-z0-9][a-z0-9_-]{0,59}")
private val mediaPath=Regex("(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+\\.(?:webp|png|jpe?g|ogg|mp3|wav)",RegexOption.IGNORE_CASE)
private fun JSONArray.objects()=(0 until length()).map{getJSONObject(it)}
internal object StageLibrary {
    var revision by mutableIntStateOf(0)
        private set
    private var cached:List<StagePack>?=null
    private fun prefs(c:Context)=c.getSharedPreferences("stage-library",Context.MODE_PRIVATE)
    private fun parse(raw:String,folder:File?,verifyFiles:Boolean=true):StagePack {
        val m=JSONObject(raw)
        val id=m.getString("id")
        require(m.getInt("format")==1 && packId.matches(id)){"素材包格式无效"}
        val title=m.getString("title").also{require(it.isNotBlank())}
        fun path(value:String,image:Boolean):String {
            require(mediaPath.matches(value) && (value.substringAfterLast('.').lowercase() in listOf("webp","jpg","jpeg","png"))==image){"素材类型或路径无效"}
            require(!verifyFiles || folder==null || File(folder,value).let{it.isFile && it.length()>0}){"素材缺失："+value}
            return value
        }
        val chars=m.getJSONArray("characters").objects().also{require(it.size<=1500)}.map{c->
            val key=c.getString("id").also{require(packId.matches(it))}
            val name=c.getString("name").also{require(it.isNotBlank())}
            val suits=c.getJSONArray("outfits").objects().also{require(it.size in 1..64)}.map{o->
                val mood=o.getJSONObject("moods")
                val paths=mood.keys().asSequence().associateWith{path(mood.getString(it),true)}
                require("calm" in paths)
                StageOutfit(o.getString("name").also{require(it.isNotBlank())},paths,o.optDouble("focusX",.5).toFloat().takeIf{it in .08f.. .92f}?:.5f,o.optDouble("focusY",.18).toFloat().takeIf{it in .08f.. .39f}?:.18f)
            };StagePreset(id+"/"+key,name,suits,folder)
        }
        require(chars.distinctBy{it.key}.size==chars.size)
        val media=m.getJSONArray("shared").objects().also{require(it.size<=4500)}.map{a->
            val kind=a.getString("kind").also{require(it in listOf("background","music","sound"))}
            val file=path(a.getString("file"),kind=="background")
            val tags=a.getJSONArray("tags")
            StageMedia(id+"/"+file,a.getString("name"),file,kind,(0 until tags.length()).map{tags.getString(it)},folder)
        }
        return StagePack(id,title,chars,media,folder,m.optInt("revision",1))
    }
    @Synchronized fun packs(c:Context):List<StagePack>{
        cached?.let{return it}
        val map=linkedMapOf<String,StagePack>()
        if(c.assets.list("stage-library").orEmpty().contains("manifest.json")){
            val built=c.assets.open("stage-library/manifest.json").bufferedReader().use{parse(it.readText(),null)}
            map[built.id]=built
        }
        prefs(c).all.filterKeys{it.startsWith("pack/")}.values.filterIsInstance<String>().forEach{key->
            val dir=File(c.filesDir,"stage-packs/"+key)
            runCatching{parse(File(dir,"manifest.json").readText(),dir,false)}.getOrNull()?.let{if(it.edition >= (map[it.id]?.edition ?: 0))map[it.id]=it}
        }
        return map.values.toList().also{cached=it}
    }
    fun bound(c:Context,r:Conversation?):StagePreset? {
        if(r==null)return null
        return packs(c).flatMap{it.people}.firstOrNull{if(r.stagePreset.isEmpty())it.name==r.name.substringBefore('（').substringBefore('(').trim() else it.key==r.stagePreset}
    }
    private val images=object:android.util.LruCache<String,android.graphics.Bitmap>((Runtime.getRuntime().maxMemory()/8).coerceIn(12L*1024*1024,48L*1024*1024).toInt()){
        override fun sizeOf(key:String,value:android.graphics.Bitmap)=value.allocationByteCount
    }
    fun image(c:Context,folder:File?,file:String,maxEdge:Int=1600):android.graphics.Bitmap? {
        val key=(folder?.path?:"built-in")+"/"+file+"@"+maxEdge
        images.get(key)?.let{return it}
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        open(c,folder,file).use{BitmapFactory.decodeStream(it,null,bounds)}
        val options=BitmapFactory.Options().apply{inSampleSize=imageSample(bounds.outWidth,bounds.outHeight,maxEdge)}
        return open(c,folder,file).use{BitmapFactory.decodeStream(it,null,options)}?.also{images.put(key,it)}
    }
    private fun open(c:Context,folder:File?,file:String):InputStream=if(folder==null)c.assets.open("stage-library/"+file) else File(folder,file).inputStream()
    fun inspect(c:Context,uri:Uri):StagePack{
        val dir=unpackImportZip(c,uri,false)
        try{return parse(File(dir,"manifest.json").readText(),dir)}
        catch(t:Throwable){dir.deleteRecursively();throw t}
    }
    @Synchronized fun installIfNewer(c:Context,p:StagePack){
        if(packs(c).none{it.id==p.id&&it.edition>=p.edition})install(c,p)
    }
    @Synchronized fun install(c:Context,p:StagePack){
        val src=requireNotNull(p.folder)
        val id=UUID.randomUUID().toString()
        val dir=File(c.filesDir,"stage-packs/"+id)
        dir.parentFile?.mkdirs()
        check(src.renameTo(dir)){"保存素材失败"}
        val old=prefs(c).getString("pack/"+p.id,null)
        if(!prefs(c).edit().putString("pack/"+p.id,id).commit()){dir.deleteRecursively();error("保存素材失败")}
        cached=null;revision++
        old?.let{File(dir.parentFile,it).deleteRecursively()}
    }
    private fun designKey(room:String,place:String,kind:String)=JSONArray(listOf(room,if(kind=="background")place else "",kind)).toString()
    fun design(c:Context,room:String,place:String,kind:String)=prefs(c).getString(designKey(room,place,kind),"").orEmpty()
    fun select(c:Context,room:String,place:String,kind:String,value:String){prefs(c).edit().putString(designKey(room,place,kind),value).apply();revision++}
    fun resolve(c:Context,room:String,place:String,kind:String):StageMedia?{
        val key=design(c,room,place,kind)
        val choices=packs(c).flatMap{it.shared}.filter{it.kind==kind}
        choices.find{it.key==key}?.let{return it}
        if(key.isNotEmpty()||kind!="background")return null
        return choices.mapNotNull{item->item.tags.filter{it.isNotBlank()&&place.contains(it,true)}.maxOfOrNull{it.length}?.let{item to it}}.maxByOrNull{it.second}?.first
    }
}
