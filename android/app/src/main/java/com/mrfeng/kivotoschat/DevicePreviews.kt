package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID

private const val jpegPrefix="data:image/jpeg;base64,"
private const val webpPrefix="data:image/webp;base64,"
private fun previewBase64(url:String):String?=when{
    url.startsWith(jpegPrefix)->url.removePrefix(jpegPrefix)
    url.startsWith(webpPrefix)->url.removePrefix(webpPrefix)
    else->null
}
private fun digestPreview(s:String)=MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it)}
internal fun validatePreview(o:JSONObject){
    for(k in listOf("id","owner","item"))require(Regex("[a-zA-Z0-9_-]{1,80}").matches(o.getString(k)))
    val slot=o.getString("slot");val owner=o.getString("owner");val item=o.getString("item")
    require(slot in setOf("avatar","cover","message","post","sticker")&&o.getString("label").length<=60)
    require(o.getString("id")==digestPreview("$slot/$owner/$item") && (slot!="sticker"||owner=="local-user"))
    val url=o.getString("url")
    require(url.length<=44000&&(url.startsWith(jpegPrefix+"/9j/")||url.startsWith(webpPrefix+"UklGR")))
}
private fun previewFileId(url:String)=UUID.nameUUIDFromBytes(Base64.decode(requireNotNull(previewBase64(url)),Base64.NO_WRAP)).toString()
private val bitmapPreviews=object:android.util.LruCache<String,String>(6*1024*1024){
    override fun sizeOf(key:String,value:String)=value.length*2
}
@Suppress("DEPRECATION")
private fun makePreview(c:Context,fileId:String,preserveAlpha:Boolean=false):String?{
    val f=stickerFile(c,fileId)?.takeIf{it.isFile}?:return null
    val cacheKey="v2:${if(preserveAlpha)1 else 0}:${f.path}:${f.length()}:${f.lastModified()}"
    bitmapPreviews.get(cacheKey)?.let{return it}
    val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeFile(f.path,opt)
    if(opt.outWidth<=0||opt.outHeight<=0)return null
    opt.inJustDecodeBounds=false;opt.inSampleSize=1
    while(maxOf(opt.outWidth,opt.outHeight)/opt.inSampleSize>384)opt.inSampleSize*=2
    val src=BitmapFactory.decodeFile(f.path,opt)?:return null
    val scale=minOf(1.0,192.0/maxOf(src.width,src.height))
    val out=Bitmap.createScaledBitmap(src,maxOf(1,(src.width*scale).toInt()),maxOf(1,(src.height*scale).toInt()),true)
    return try{
        val hasAlpha=preserveAlpha||out.hasAlpha()
        if(hasAlpha){
            for(quality in listOf(80,68,55)){
                val webpBytes=ByteArrayOutputStream()
                if(out.compress(Bitmap.CompressFormat.WEBP,quality,webpBytes)){
                    val candidate=webpPrefix+Base64.encodeToString(webpBytes.toByteArray(),Base64.NO_WRAP)
                    if(candidate.length<=44000){
                        bitmapPreviews.put(cacheKey,candidate)
                        return candidate
                    }
                }
            }
        }
        val flat=if(out.hasAlpha()){
            val bg=Bitmap.createBitmap(out.width,out.height,Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(bg).apply{drawColor(android.graphics.Color.WHITE);drawBitmap(out,0f,0f,null)}
            bg
        }else out
        try{
            val bytes=ByteArrayOutputStream();check(flat.compress(Bitmap.CompressFormat.JPEG,72,bytes))
            (jpegPrefix+Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP)).also{require(it.length<=44000);bitmapPreviews.put(cacheKey,it)}
        }finally{if(flat!==out)flat.recycle()}
    }finally{if(src!==out)out.recycle();src.recycle()}
}
internal fun collectDevicePreviews(c:Context,state:DeviceRows,world:String,selection:SyncSelection?=null,library:Boolean=true):Map<String,String>{
    val prefix="media/$world/"
    val result=mutableMapOf<String,String>();var bytes=0
    val old=state.shared.filterKeys{it.startsWith(prefix)}.values.map(::JSONObject)
    val profiles=selection==null||"profile" in selection.groups
    val stickers=library&&(selection==null||"context" in selection.groups)
    if(selection!=null)for(p in old){
        val slot=p.getString("slot")
        if(if(slot=="avatar"||slot=="cover") profiles&&selection.has(p.getString("owner")) else slot=="sticker"&&stickers)continue
        result[prefix+p.getString("id")]=p.toString();bytes+=p.getString("url").length
    }
    val cache=old.associateBy{previewFileId(it.getString("url"))}
    fun add(slot:String,owner:String,item:String,source:String,label:String=""){
        if(source.isEmpty())return
        val keepAlpha=slot=="sticker"||slot=="message"
        val known=cache[source]?.takeUnless{keepAlpha&&it.optString("url").startsWith(jpegPrefix)}
        val url=known?.getString("url")?:makePreview(c,source,keepAlpha)?:return
        val stable=if(slot=="sticker")known?.takeIf{it.optString("slot")=="sticker"}?.getString("item")?:digestPreview(url) else item
        val id=digestPreview("$slot/$owner/$stable");bytes+=url.length
        require(bytes<=16*1024*1024){"本世界线缩略图超过16 MiB，可通过文件卡传送图片。"}
        result[prefix+id]=JSONObject().put("id",id).put("slot",slot).put("owner",owner).put("item",stable).put("label",label.take(60)).put("url",url).toString()
    }
    if(library&&profiles)add("avatar","local-user","local-user",state.userAvatar)
    for(r in state.room.filter{it.worldline.id==world&&(selection==null||selection.has(it.id))}){
        if(!profiles)continue
        add("avatar",r.id,r.id,r.avatarId);add("cover",r.id,r.id,r.contactCard.coverId)
        if(selection==null)for(m in r.messages)if(m.status in setOf("complete","proactive"))add("message",r.id,m.id,m.stickerId)
        if(selection==null)for(p in r.moments)add("post",r.id,p.id,p.imageId)
    }
    if(selection==null)for(p in state.userPosts[world].orEmpty())add("post","local-user",p.id,p.imageId)
    if(stickers)for(s in StickerStore(c).list())add("sticker","local-user",s.id,s.id,s.label)
    return state.shared.filterKeys{!it.startsWith(prefix)}+result
}
private fun installPreview(c:Context,url:String):String{
    val bytes=Base64.decode(requireNotNull(previewBase64(url)){"缩略图格式无效。"},Base64.NO_WRAP)
    val opt=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)
    require((opt.outMimeType=="image/jpeg"||opt.outMimeType=="image/webp")&&opt.outWidth in 1..192&&opt.outHeight in 1..192){"缩略图内容无效。"}
    val id=UUID.nameUUIDFromBytes(bytes).toString();val f=stickerFile(c,id)!!
    if(!f.isFile){f.parentFile!!.mkdirs();val atomic=AtomicFile(f);val stream=atomic.startWrite()
        try{stream.write(bytes);atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}}
    return id
}
internal fun installDevicePreviews(c:Context,old:DeviceRows,next:DeviceRows):Pair<DeviceRows,List<Sticker>>{
    val rooms=next.room.associateByTo(linkedMapOf()){it.id};val posts=next.userPosts.toMutableMap();val stickers=mutableListOf<Sticker>()
    val prior=old.room.associateBy{it.id}
    var userAvatar=next.userAvatar
    for((k,v) in old.shared)if(k.startsWith("media/")&&k !in next.shared){
        val p=JSONObject(v);val owner=p.getString("owner");val room=rooms[owner]
        when(p.getString("slot")){
            "avatar"->if(owner=="local-user")userAvatar="" else if(room!=null)rooms[owner]=room.copy(avatarId="")
            "cover"->if(room!=null)rooms[owner]=room.copy(contactCard=room.contactCard.copy(coverId=""))
        }
    }
    val library by lazy { StickerStore(c).list() }
    for((key,raw) in next.shared){
        if(!key.startsWith("media/"))continue
        val p=JSONObject(raw);val world=key.split('/')[1];val owner=p.getString("owner");val item=p.getString("item");val slot=p.getString("slot")
        val room=rooms[owner]?.takeIf{it.worldline.id==world}
        if(old.shared[key]==raw){
            val existed=when(slot){"message"->prior[owner]?.messages?.any{it.id==item}==true
                "post"->(if(owner=="local-user")old.userPosts[world] else prior[owner]?.moments)?.any{it.id==item}==true
                "sticker"->true
                else->owner=="local-user"||prior.containsKey(owner)}
            if(existed)continue
        }
        fun file()=installPreview(c,p.getString("url"))
        when(slot){
            "avatar"->if(owner=="local-user"&&item==owner)userAvatar=file() else if(room!=null&&item==owner)rooms[owner]=room.copy(avatarId=file())
            "cover"->if(room!=null&&item==owner)rooms[owner]=room.copy(contactCard=room.contactCard.copy(coverId=file()))
            "message"->if(room!=null)rooms[owner]=room.copy(messages=room.messages.map{if(it.id==item&&it.status!="withdrawn")it.copy(stickerId=file()) else it})
            "post"->{
                fun image(post:RoleMoment)=if(post.id==item)post.copy(imageId=file())else post
                if(owner=="local-user")posts[world]=posts[world].orEmpty().map(::image)
                else if(room!=null)rooms[owner]=room.copy(moments=room.moments.map(::image))
            }
            "sticker"->{
                val url=p.getString("url")
                val keyFromBytes=previewFileId(url)
                val local=library.firstOrNull{it.id==keyFromBytes}?:library.firstOrNull{makePreview(c,it.id)==url}
                stickers+=Sticker(local?.id?:file(),p.optString("label").ifBlank{"表情"})
            }
        }
    }
    return next.copy(room=rooms.values.toList(),userPosts=posts,userAvatar=userAvatar) to stickers
}


internal fun refreshSelectedPreviews(c:Context,old:DeviceRows,scope:SyncScope):Map<String,String>{
    val worlds=old.room.filter{scope.phone.has(it.id)}.map{it.worldline.id}.distinct().sorted()
        .ifEmpty{if(scope.phone.roles==null)listOf(BASE_WORLDLINE) else emptyList()}
    val library=if(BASE_WORLDLINE in worlds)BASE_WORLDLINE else worlds.firstOrNull()
    return worlds.fold(old.shared){rows,w->collectDevicePreviews(c,old.copy(shared=rows),w,scope.phone,w==library)}
}

internal fun removedDeviceStickers(c:Context,old:DeviceRows,next:DeviceRows):Set<String>{
    val removed=old.shared.filterKeys{it.startsWith("media/")&&it !in next.shared}.values.map(::JSONObject)
        .filter{it.optString("slot")=="sticker"}.map{it.getString("url")}.toMutableSet()
    if(removed.isEmpty())return emptySet()
    for((k,v) in next.shared)if(k.startsWith("media/")){
        val p=JSONObject(v);if(p.optString("slot")=="sticker")removed.remove(p.optString("url"))
    }
    val ids=removed.map(::previewFileId).toSet()
    return StickerStore(c).list().filter{it.id in ids||makePreview(c,it.id) in removed}.mapTo(mutableSetOf()){it.id}
}
