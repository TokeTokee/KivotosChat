package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream

internal fun imageSample(width:Int,height:Int,edge:Int):Int {
    require(width>0&&height>0){"图片格式无法读取。"}
    var sample=1
    while(maxOf(width,height)/sample>edge)sample*=2
    return sample
}
internal fun readPreparedImage(context:Context,uri:Uri,edge:Int=2048):Bitmap {
    val resolver=context.contentResolver
    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
    (resolver.openInputStream(uri) ?: error("无法读取图片")).use{BitmapFactory.decodeStream(it,null,bounds)}
    val bitmap=resolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply{inSampleSize=imageSample(bounds.outWidth,bounds.outHeight,edge)})} ?: error("图片解码失败")
    val orientation=runCatching{resolver.openInputStream(uri)!!.use{ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,1)}}.getOrDefault(1)
    val matrix=Matrix().apply{when(orientation){2->setScale(-1f,1f);3->setRotate(180f);4->setScale(1f,-1f);5->{setRotate(90f);postScale(-1f,1f)};6->setRotate(90f);7->{setRotate(270f);postScale(-1f,1f)};8->setRotate(270f)}}
    return if(matrix.isIdentity)bitmap else Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,matrix,true).also{if(it!==bitmap)bitmap.recycle()}
}
internal fun avatarCrop(bitmap:Bitmap,zoom:Float,x:Float,y:Float):Bitmap {
    val side=(minOf(bitmap.width,bitmap.height)/zoom.coerceIn(1f,4f)).toInt().coerceAtLeast(1)
    val left=((bitmap.width-side)*x.coerceIn(0f,1f)).toInt();val top=((bitmap.height-side)*y.coerceIn(0f,1f)).toInt()
    val cropped=Bitmap.createBitmap(bitmap,left,top,side,side)
    val result=Bitmap.createScaledBitmap(cropped,512,512,true)
    // Return a separate allocation so the preview keeps its own bitmap.
    val owned=if(result===bitmap)result.copy(Bitmap.Config.ARGB_8888,false)else result
    if(cropped!==bitmap&&cropped!==owned)cropped.recycle()
    return owned
}
internal fun compressedImageBytes(bitmap:Bitmap,maxBytes:Int=5*1024*1024):ByteArray {
    val output=ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.PNG,100,output)
    if(output.size()<=maxBytes)return output.toByteArray()
    for(quality in listOf(90,80,65)){output.reset();bitmap.compress(Bitmap.CompressFormat.WEBP,quality,output);if(output.size()<=maxBytes)return output.toByteArray()}
    error("图片压缩后仍过大。")
}
