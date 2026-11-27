package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONArray
import org.json.JSONObject

private val archiveId=Regex("[a-z0-9][a-z0-9_-]{0,59}")
private val stageFile=Regex("(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+\\.(webp|png|jpe?g|ogg|mp3|wav)",RegexOption.IGNORE_CASE)
private val cardFile=Regex("cards/[a-zA-Z0-9_-]+\\.json",RegexOption.IGNORE_CASE)
private val avatarFile=Regex("avatars/[a-zA-Z0-9_-]+\\.(webp|png|jpe?g)",RegexOption.IGNORE_CASE)
internal fun unpackImportZip(c:Context,uri:Uri,roles:Boolean):File {
    val dir=File(c.cacheDir,"pack-preview-"+UUID.randomUUID())
    check(dir.mkdir()){"无法建立导入目录"}
    try{
        val limit=if(roles)96L*1024*1024 else 2L*1024*1024*1024
        val fileLimit=(if(roles)2 else 16)*1024*1024
        var sum=0L;var count=0
        ZipInputStream(requireNotNull(c.contentResolver.openInputStream(uri)){"无法读取压缩包"}.buffered()).use{zip->
            val buffer=ByteArray(65536)
            while(true){
                val entry=zip.nextEntry?:break
                require(++count<=(if(roles)3000 else 15000)){"素材条目过多"}
                if(entry.isDirectory)continue
                val n=entry.name
                require(n=="manifest.json"||n=="credits.json"||(if(roles)cardFile.matches(n)||avatarFile.matches(n) else stageFile.matches(n))){"包内路径无效：$n"}
                val f=File(dir,n)
                require(!f.exists()){"重复文件：$n"}
                f.parentFile?.mkdirs()
                var size=0L
                f.outputStream().buffered().use{out->while(true){
                    val bytes=zip.read(buffer);if(bytes<0)break
                    size+=bytes;sum+=bytes
                    require(size<=fileLimit&&sum<=limit){"压缩包超过容量限制"}
                    out.write(buffer,0,bytes)
                }}
                require(size>0){"文件为空：$n"}
            }
        }
        require(File(dir,"manifest.json").isFile){"缺少 manifest.json"}
        return dir
    }catch(t:Throwable){dir.deleteRecursively();throw t}
}
internal data class ImportRole(val id:String,val card:CharacterCard,val avatar:File,val bio:String,val preset:String)
internal data class ImportRolePack(val id:String,val title:String,val dir:File,val entries:List<ImportRole>)
internal fun readRolePack(c:Context,uri:Uri):ImportRolePack{
    val dir=unpackImportZip(c,uri,true)
    try{
        val m=JSONObject(File(dir,"manifest.json").readText())
        require(m.getInt("format")==1&&m.optString("kind")=="kivotos-role-pack"){"请选择角色包 ZIP"}
        val id=m.getString("id");val title=m.getString("title");val rows=m.getJSONArray("characters")
        require(archiveId.matches(id)&&title.isNotBlank()&&rows.length() in 1..1000){"角色包清单无效"}
        val seen=mutableSetOf<String>()
        val entries=(0 until rows.length()).map{index->
            val r=rows.getJSONObject(index);val key=r.getString("id")
            val card=r.getString("card");val avatar=r.getString("avatar");val bio=r.getString("bio").trim()
            val preset=r.optString("stagePreset")
            require(archiveId.matches(key)&&seen.add(key)&&cardFile.matches(card)&&avatarFile.matches(avatar)&&bio.length in 1..300){"角色条目无效：$key"}
            require(preset.isEmpty()||preset.split('/').let{it.size==2&&it.all(archiveId::matches)}){"演出预设编号无效：$key"}
            val photo=File(dir,avatar);val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeFile(photo.path,bounds)
            require(bounds.outWidth in 1..2048&&bounds.outHeight in 1..2048){"头像缺失、损坏或超过 2048 像素：$key"}
            ImportRole(key,parseCharacterCard(File(dir,card).readText()),photo,bio,preset)
        }
        return ImportRolePack(id,title,dir,entries)
    }catch(t:Throwable){dir.deleteRecursively();throw t}
}
internal fun packedRoleId(pack:String,key:String,world:String):String{
    val input=JSONArray(listOf(pack,key,world)).toString().replace("\\/","/")
    val hash=MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8)).take(16).joinToString(""){"%02x".format(it)}
    return listOf(hash.take(8),hash.substring(8,12),hash.substring(12,16),hash.substring(16,20),hash.substring(20)).joinToString("-")
}
