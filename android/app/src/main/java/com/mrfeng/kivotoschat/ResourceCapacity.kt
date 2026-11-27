package com.mrfeng.kivotoschat

import android.content.Context
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONObject

internal const val MIB=1024L*1024L
internal data class ResourceCapacity(val fileMB:Long=512,val cacheMB:Long=32768,val textChars:Int=32000,val officeMB:Int=64,val queueChars:Int=256000){
    fun checked():ResourceCapacity{require(fileMB in 1..10240&&cacheMB in fileMB..131072&&textChars in 6000..1000000&&officeMB in 8..512&&queueChars in textChars..4000000);return this}
}
internal object ResourceSettings{
    @Volatile var current=ResourceCapacity();private set
    fun load(c:Context){val p=c.getSharedPreferences("resource-capacity-v1",0);current=runCatching{ResourceCapacity(p.getLong("fileMB",512),p.getLong("cacheMB",32768),p.getInt("textChars",32000),p.getInt("officeMB",64),p.getInt("queueChars",256000)).checked()}.getOrDefault(ResourceCapacity())}
    fun save(c:Context,v:ResourceCapacity){v.checked();check(c.getSharedPreferences("resource-capacity-v1",0).edit().putLong("fileMB",v.fileMB).putLong("cacheMB",v.cacheMB).putInt("textChars",v.textChars).putInt("officeMB",v.officeMB).putInt("queueChars",v.queueChars).commit());current=v}
}
internal data class LocalResourceFile(val id:String,val name:String,val size:Long,val hash:String,val time:Long){
    fun json()=JSONObject().put("id",id).put("name",name).put("size",size).put("hash",hash).put("time",time)
}
/** Stream originals to private disk. The model receives only the explicitly selected text window. */
internal class ResourceFileStore(private val root:File){
    companion object{private val lock=Any()}
    private fun safe(id:String):File{require(UUID.fromString(id).toString()==id);return File(root,"$id.bin")}
    fun list():List<LocalResourceFile> = synchronized(lock){root.listFiles().orEmpty().filter{it.name.endsWith(".json")}.mapNotNull{f->runCatching{val o=JSONObject(f.readText());val id=o.getString("id");require(f.name=="$id.json");val b=safe(id);require(b.isFile&&b.length()==o.getLong("size"));LocalResourceFile(id,o.getString("name"),b.length(),o.getString("hash"),o.getLong("time"))}.getOrNull()}.sortedByDescending{it.time}}
    fun file(row:LocalResourceFile):File=safe(row.id).also{require(it.isFile&&it.length()==row.size){"本地原件已失效，请重新选择。"}}
    fun derive(row:LocalResourceFile,capacity:ResourceCapacity,produce:()->String):File=synchronized(lock){
        file(row);val dest=File(root,"${row.id}.extract-v1");if(dest.isFile)return@synchronized dest
        val text=produce();val temp=File(root,"${row.id}.extractpart")
        try{temp.outputStream().bufferedWriter(Charsets.UTF_8).use{it.write(text)}
            val used=root.listFiles().orEmpty().filter{it.extension!="json"&&it!=temp}.sumOf{it.length()}
            require(used+temp.length()<=capacity.cacheMB*MIB&&root.usableSpace>64*MIB){"提取缓存超过容量或剩余空间不足。"};check(temp.renameTo(dest));dest
        }finally{temp.delete()}
    }
    fun remove(row:LocalResourceFile)=synchronized(lock){check(!safe(row.id).exists()||safe(row.id).delete());File(root,"${row.id}.json").delete();File(root,"${row.id}.extract-v1").delete();Unit}
    fun clearDerivedCache(): CacheCleanup = synchronized(lock) {
        val files=root.listFiles().orEmpty().filter { file ->
            val id=file.name.substringBeforeLast('.')
            runCatching { UUID.fromString(id).toString()==id }.getOrDefault(false) &&
                (file.extension in setOf("extract-v1","extractpart","part") ||
                    (file.extension=="bin" && !File(root,"$id.json").exists()))
        }
        deleteCacheFiles(files)
    }
    fun acceptDownload(name:String,stage:File,size:Long,hash:String,limits:ResourceCapacity,checkActive:()->Unit):LocalResourceFile {
        limits.checked()
        require(size in 1..limits.fileMB*MIB && stage.length()==size) { "下载文件长度超出设置或与原件不符。" }
        val digest=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(65536)
        stage.inputStream().use { stream ->
            while (true) {
                checkActive()
                val count=stream.read(buffer)
                if(count<0) break
                digest.update(buffer,0,count)
            }
        }
        if(digest.digest().joinToString("") { "%02x".format(it) } != hash) {
            stage.delete()
            error("整文件校验失败，已清理无效副本。")
        }
        return synchronized(lock) {
            checkActive()
            require(root.mkdirs() || root.isDirectory)
            val used=root.listFiles().orEmpty().filter { it.extension!="json" }.sumOf { it.length() }
            require(size<=limits.cacheMB*MIB-used) { "本地文件缓存额度不足，请在容量与资源清理或调大。" }
            val id=UUID.randomUUID().toString()
            val row=LocalResourceFile(id,name,size,hash,System.currentTimeMillis())
            val target=safe(id)
            val meta=File(root,"$id.json")
            check(stage.renameTo(target)) { "无法保存已校验的文件，暂存内容已保留。" }
            try {
                meta.writeText(row.json().toString())
            } catch(e:Exception) {
                target.renameTo(stage)
                meta.delete()
                throw e
            }
            row
        }
    }
    fun import(name:String,input:InputStream,limits:ResourceCapacity,free:()->Long={root.usableSpace},reuseIdentical:Boolean=false,progress:(Long)->Unit={}):LocalResourceFile=synchronized(lock){
        limits.checked();require(name.length in 1..116&&name.none{it.isISOControl()||it=='/'||it=='\\'}){"文件名无效。"}
        require(root.mkdirs()||root.isDirectory);val used=root.listFiles().orEmpty().filter{it.extension!="json"}.sumOf{it.length()};val id=UUID.randomUUID().toString();val temp=File(root,"$id.part");val target=safe(id);val meta=File(root,"$id.json")
        var size=0L;val digest=MessageDigest.getInstance("SHA-256");val buffer=ByteArray(65536)
        try{temp.outputStream().use{out->while(true){val n=input.read(buffer);if(n<0)break;size+=n
            require(size<=limits.fileMB*MIB){"文件超过当前${limits.fileMB}MB上限。"}
            require(size<=limits.cacheMB*MIB-used){"本地文件缓存额度不足，请在容量与资源清理或调大。"}
            require(free()>64*MIB+n){"设备剩余空间不足，已停止导入。"}
            out.write(buffer,0,n);digest.update(buffer,0,n);progress(size)
        };out.fd.sync()};require(size>0){"文件为空。"}
            val hash=digest.digest().joinToString(""){"%02x".format(it)}
            if(reuseIdentical) list().firstOrNull{it.name==name&&it.size==size&&it.hash==hash}?.let{
                check(temp.delete()){"无法清理重复的临时原件。"}
                return@synchronized it
            }
            check(temp.renameTo(target))
            val row=LocalResourceFile(id,name,size,hash,System.currentTimeMillis());meta.writeText(row.json().toString());row
        }catch(e:Throwable){temp.delete();target.delete();meta.delete();throw e}
    }
}
internal data class CacheCleanup(val files:Int=0,val bytes:Long=0,val failed:Int=0) {
    operator fun plus(other:CacheCleanup)=CacheCleanup(files+other.files,bytes+other.bytes,failed+other.failed)
}

internal fun deleteCacheFiles(files:List<File>):CacheCleanup {
    var result=CacheCleanup()
    for(file in files){
        val bytes=file.length()
        result+=if(file.delete())CacheCleanup(1,bytes) else if(file.exists())CacheCleanup(failed=1) else CacheCleanup()
    }
    return result
}

internal fun resourceFileStore(c:Context)=ResourceFileStore(File(c.filesDir,"resource-originals-v1"))
internal fun resourceAttachmentContextBudget(current:Int,files:List<ChatAttachment>):Int =
    maxOf(current,(attachmentMessageText(ChatMessage(text="分析附件",mine=true,attachments=files)).length.toLong()+8192).coerceAtMost(1000000).toInt())
internal data class ResourceTextWindow(val attachment:ChatAttachment,val offset:Long,val next:Long?,val partial:Boolean)
internal fun resourceTextWindow(row:LocalResourceFile,file:File,offset:Long,chars:Int):ResourceTextWindow{
    require(offset>=0&&chars in 1..1000000)
    val content=java.io.InputStreamReader(file.inputStream(),Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)).use{reader->
        var skipped=0L;val discard=CharArray(8192);while(skipped<offset){val n=reader.read(discard,0,minOf(discard.size.toLong(),offset-skipped).toInt());require(n>=0){"起始位置超过文件正文。"};skipped+=n}
        val out=StringBuilder();val buf=CharArray(8192);while(out.length<=chars){val n=reader.read(buf,0,minOf(buf.size,chars+1-out.length));if(n<0)break;out.append(buf,0,n)};out.toString()
    }
    val partial=content.length>chars;var consumed=minOf(chars,content.length);if(partial&&content[consumed-1].isHighSurrogate())consumed--
    val selected=content.take(consumed).removePrefix(if(offset==0L)"\uFEFF"else"")
    require(selected.isNotBlank()&&!selected.contains('\u0000')){"本段没有可用文字；不支持二进制文件或非UTF-8文本。"}
    val note="[原文件 ${row.name}；${row.size}字节；SHA256 ${row.hash}；选定字符 ${offset+1}-${offset+selected.length}；"+(if(partial||offset>0)"仅此片段，不能声称读取全文"else"正文已读完")+"]\n"
    return ResourceTextWindow(ChatAttachment(officeTextCopyName(row.name),note+selected),offset,if(partial)offset+consumed else null,partial||offset>0)
}
