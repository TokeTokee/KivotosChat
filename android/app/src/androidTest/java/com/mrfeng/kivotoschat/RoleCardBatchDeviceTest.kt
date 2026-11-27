package com.mrfeng.kivotoschat

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

class RoleCardBatchDeviceTest{
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()
    @Test fun folderAndNamesakeSidecars(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val folder=File(c.cacheDir,"paired-card-fixture").apply{mkdirs()}
        val png=java.io.ByteArrayOutputStream().also{out->
            val b=android.graphics.Bitmap.createBitmap(4,4,android.graphics.Bitmap.Config.ARGB_8888)
            b.compress(android.graphics.Bitmap.CompressFormat.PNG,95,out);b.recycle()
        }.toByteArray()
        val blob=java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(blob).use{z->
            fun add(path:String,bytes:ByteArray){z.putNextEntry(java.util.zip.ZipEntry(path));z.write(bytes);z.closeEntry()}
            for((base,name) in listOf("目录/角色" to "甲","乙" to "乙","丙" to "丙")){
                val json=org.json.JSONObject().put("spec","chara_card_v3").put("data",org.json.JSONObject().put("name",name).put("description","设定").put("creator_notes","作者备注"))
                add(base+".json",json.toString().toByteArray())
            }
            add("目录/avatar.png",png);add("目录/简介.txt"," 目录签名 ".toByteArray())
            add("乙.png",png);add("乙.简介.txt","同名签名".toByteArray())
        }
        val issues=mutableListOf<String>()
        val cards=readCardArchive(blob.toByteArray().inputStream(),folder,issues).associateBy{it.name}
        assertTrue(issues.toString(),issues.isEmpty())
        for((name,signature) in listOf("甲" to "目录签名","乙" to "同名签名","丙" to "")){
            val d=cards.getValue(name);assertEquals(signature,d.conversation("dialogue").contactCard.introduction)
            assertEquals(name!="丙",d.avatar!=null);assertEquals("作者备注",d.card.notes)
        }
    }
    @Test fun realCards(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val zip=File(c.cacheDir,"cards.zip");Assume.assumeTrue(zip.isFile)
        val folder=File(c.cacheDir,"fixture-cards").apply{mkdirs()}
        val inputs=ZipFile(zip).use{z->z.entries().asSequence().mapIndexed{i,e->File(folder,"$i.json").also{f->z.getInputStream(e).use{src->f.outputStream().use{src.copyTo(it)}}}}.toList()}
        val expected=inputs.map{parseCharacterCard(it.readText())}
        val broken=File(folder,"bad.json").apply{writeText("broken")}
        val uris=listOf(zip,broken).map(Uri::fromFile)
        val batch=RoleCardBatch()
        val vm=compose.runOnIdle{ChatRuntime.get(c)}
        compose.waitUntil(30000){vm.loaded}
        val before=vm.conversations.map{it.id}.toSet()
        val storeFile=File(c.filesDir,"conversations-v1.json")
        val original=storeFile.takeIf{it.isFile}?.readBytes()
        var committed=0
        compose.setContent{MaterialTheme{if(batch.active)CardBatchPreview(batch,vm::saveCardBatch){n,_->committed=n}}}
        fun open(){compose.runOnIdle{batch.start(c,uris,vm.activeWorldline,"dialogue")};compose.waitUntil(60000){batch.pages.size==109&&batch.issues.size==1&&batch.loading.isEmpty()}}
        open();compose.onNodeWithText("取消").performClick()
        assertArrayEquals(original,storeFile.takeIf{it.isFile}?.readBytes())
        assertEquals(before,vm.conversations.map{it.id}.toSet())
        open()
        compose.onNodeWithContentDescription("下一张").performClick()
        compose.onNode(hasSetTextAction() and hasText("角色名称")).performTextReplacement("批量实测")
        compose.onNodeWithContentDescription("上一张").performClick()
        compose.onNodeWithContentDescription("删除当前卡片").performClick()
        compose.onNodeWithText("确认移除").performClick()
        compose.onNodeWithText("全部确定（108）").performClick()
        compose.waitUntil(90000){committed==108}
        val rows=runBlocking{ChatStore(c).load()}.filter{it.id !in before}
        assertEquals(expected.drop(1).mapIndexed{i,card->if(i==0)"批量实测" else card.name},rows.map{it.name})
        expected.drop(1).zip(rows).forEachIndexed{i,(card,row)->
            assertTrue("persona on page ${i+2}",card.persona==row.persona)
            assertTrue("greeting on page ${i+2}",card.greeting==row.greeting)
            assertTrue("source on page ${i+2}",card.sourceJson==row.sourceCardJson)
        }
    }
}
