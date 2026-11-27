package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class StickerBulkTest {
    @Test fun bulkRemovalSurvivesReloadAndPreservesHistoricalImageFiles() {
        val context=RuntimeEnvironment.getApplication()
        val items=(1..3).map{Sticker("00000000-0000-0000-0000-"+it.toString().padStart(12,'0'),"表情$it")}
        val store=StickerStore(context)
        store.mergeLibrary(items)
        items.forEach{stickerFile(context,it.id)!!.apply{parentFile!!.mkdirs();writeText("fixture")}}
        store.hideMany(setOf(items[0].id,items[1].id,"unknown"))
        assertEquals(listOf(items[2]),StickerStore(context).list())
        assertTrue(items.all{stickerFile(context,it.id)!!.exists()})
        store.hideMany(emptySet())
        assertEquals(listOf(items[2]),store.list())
    }
}
