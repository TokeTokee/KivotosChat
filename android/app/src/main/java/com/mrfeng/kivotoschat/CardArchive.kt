package com.mrfeng.kivotoschat
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

internal fun makeCardDraft(path:String,bytes:ByteArray,folder:File):CardDraft{
    val card=parseCharacterCard(cardJsonFromFile(bytes))
    val source=File.createTempFile("card-",".json",folder)
    source.writeText(card.sourceJson)
    return CardDraft(path,card.copy(sourceJson=""),source)
}

internal fun readCardArchive(input:InputStream,folder:File,issues:MutableList<String>):List<CardDraft>{
    val entries=linkedMapOf<String,File>()
    val seen=mutableSetOf<String>()
    val buffer=ByteArray(16384)
    var total=0L
    ZipInputStream(input.buffered()).use{z->
        while(true){
            val entry=z.nextEntry?:break
            val path=entry.name
            require(seen.add(path)&&seen.size<=2400){"重复条目或超过条目上限"}
            require(!path.startsWith('/')&&!path.contains('\\')&&".." !in path.split('/')&&!Regex("^[A-Za-z]:").containsMatchIn(path)){"无效归档路径"}
            val ext=path.substringAfterLast('.',"").lowercase()
            val included=!entry.isDirectory && "__MACOSX" !in path.split('/') && ext in setOf("png","json","txt","jpg","jpeg","webp")
            if(included)require(entries.size<600){"超过 600 个有效条目"}
            val file=if(included)File.createTempFile("entry-",".$ext",folder) else null
            var size=0
            val out=file?.outputStream()
            try{while(true){val n=z.read(buffer);if(n<0)break;total+=n;size+=n;require(total<=128L*1024*1024&&size<=16*1024*1024){"解压内容过大"};out?.write(buffer,0,n)}}finally{out?.close()}
            if(file!=null)entries[path]=file
        }
    }
    val drafts=mutableListOf<CardDraft>()
    for(group in entries.keys.groupBy{it.substringBeforeLast('/',"")}.values){
        val cards=mutableListOf<CardDraft>();val images=mutableListOf<String>()
        for(path in group){
            val ext=path.substringAfterLast('.').lowercase()
            if(ext=="json"||ext=="png")try{cards+=makeCardDraft(path,entries.getValue(path).readBytes(),folder)}catch(e:Exception){
                val plainAvatar = ext=="png" && (e.message?.contains("没有嵌入")==true || (e.message?.contains("PNG 校验失败")==true && group.any{it.endsWith(".json",true)})) &&
                    android.graphics.BitmapFactory.Options().also{it.inJustDecodeBounds=true;android.graphics.BitmapFactory.decodeFile(entries.getValue(path).path,it)}.outWidth>0
                if(plainAvatar)images+=path else issues+=path+" · "+e.message
            }else if(ext!="txt")images+=path
        }
        for(card in cards){
            val stem=card.fileName.substringBeforeLast('.')
            val image=images.find{it.substringBeforeLast('.').equals(stem,true)}?:images.singleOrNull()?.takeIf{cards.size==1}
            val portrait=entries[image]
            if(portrait!=null){
                val options=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                android.graphics.BitmapFactory.decodeFile(portrait.path,options)
                if(options.outWidth>0 && options.outHeight>0)card.avatar=portrait else issues+=image+" · 头像无法解码"
            }
            val txt=group.find{it.equals("$stem.txt",true)||it.equals("$stem.简介.txt",true)}?:group.find{cards.size==1&&it.substringAfterLast('/').lowercase() in setOf("简介.txt","签名.txt","bio.txt","signature.txt")}
            if(txt!=null)entries.getValue(txt).bufferedReader().use{val buf=CharArray(4096);val n=it.read(buf);card.bio=if(n>0)String(buf,0,n).trimStart('\uFEFF').trim().take(1200) else ""}
        }
        drafts+=cards
    }
    return drafts
}
