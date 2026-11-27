package com.mrfeng.kivotoschat

import android.graphics.Bitmap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class InteractionImageCacheTest {
    @Test fun actualDecodedImageIsCachedWithoutFillingStickerLibrary()=runBlocking {
        org.robolectric.shadows.ShadowBitmapFactory.setAllowInvalidImageData(false)
        val context=RuntimeEnvironment.getApplication()
        val before=StickerStore(context).list()
        val bitmap=Bitmap.createBitmap(320,180,Bitmap.Config.ARGB_8888)
        val bytes=ByteArrayOutputStream().also{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}.toByteArray();bitmap.recycle()
        val id=cacheInteractionImageBytes(context,bytes,"Public cat")
        assertTrue(stickerFile(context,id)!!.length()>0)
        assertEquals(before,StickerStore(context).list())
        stickerFile(context,id)!!.delete()
        Unit
    }
    @Test fun htmlErrorPageCannotBecomeImage()=runBlocking {
        org.robolectric.shadows.ShadowBitmapFactory.setAllowInvalidImageData(false)
        val result=runCatching{cacheInteractionImageBytes(RuntimeEnvironment.getApplication(),"<html>blocked</html>".toByteArray(),"Cat")}
        assertTrue(result.isFailure)
    }
}
