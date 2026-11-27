package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class ImagePreparationTest {
    @Test fun squareCropUsesChosenSideAndKeepsOriginalAlive(){
        val b=Bitmap.createBitmap(1000,500,Bitmap.Config.ARGB_8888);b.eraseColor(Color.RED)
        for(x in 500 until 1000)for(y in 0 until 500)b.setPixel(x,y,Color.BLUE)
        val right=avatarCrop(b,1f,1f,.5f);assertEquals(512,right.width);assertEquals(Color.BLUE,right.getPixel(256,256));assertFalse(b.isRecycled)
        val left=avatarCrop(b,1f,0f,.5f);assertEquals(Color.RED,left.getPixel(256,256));left.recycle();right.recycle();b.recycle()
    }
    @Test fun cropAtExact512DoesNotGivePreviewBitmapToSaver(){val b=Bitmap.createBitmap(512,512,Bitmap.Config.ARGB_8888);val c=avatarCrop(b,1f,.5f,.5f);assertNotSame(b,c);c.recycle();assertFalse(b.isRecycled);b.recycle()}
    @Test fun importsImageOver5MBWithoutReadingWholeOriginalIntoMemory()=runBlocking {
        val context=RuntimeEnvironment.getApplication();val file=File(context.cacheDir,"large-avatar.png")
        val b=Bitmap.createBitmap(400,300,Bitmap.Config.ARGB_8888);b.eraseColor(Color.GREEN)
        file.outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it);it.write(ByteArray(6*1024*1024))};b.recycle()
        assertTrue(file.length()>5*1024*1024)
        val decoded=readPreparedImage(context,Uri.fromFile(file),512);assertEquals(400,decoded.width)
        assertTrue(compressedImageBytes(decoded).size<5*1024*1024)
        val sticker=StickerStore(context).addBitmap(decoded,"大图测试",false);assertTrue(stickerFile(context,sticker.id)!!.isFile);assertTrue(file.length()>5*1024*1024)
    }
    @Test fun ntfyCursorPersistsAndDeduplicatesReconnectMessages(){
        val context=RuntimeEnvironment.getApplication();val store=NtfyStore(context);store.prefs.edit().clear().commit()
        assertTrue(store.accept("topicA","first"));assertFalse(NtfyStore(context).accept("topicA","first"));assertTrue(store.accept("topicB","first"));assertEquals("first",store.prefs.getString("cursor:topicA",null))
    }
}
