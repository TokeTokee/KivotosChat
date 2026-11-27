package com.mrfeng.kivotoschat
import java.io.File
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class) @Config(sdk=[28])
class RoleCardBatchTest{
    @Test fun archivePairsFolderSignaturesAndKeepsCreatorNotesSeparate(){
        val dir=java.nio.file.Files.createTempDirectory("cards").toFile()
        try{
            val raw="""{"spec":"chara_card_v3","data":{"name":"角色","description":"设定","creator_notes":"作者说明"}}""".toByteArray()
            val avatar=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=")
            val bytes=java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(bytes).use{zip->
                for((name,body) in listOf("A/card.json" to raw,"A/简介.txt" to " 签名 ".toByteArray(),"A/avatar.png" to avatar,"B.json" to raw,"C.json" to raw,"C.简介.txt" to "同名签名".toByteArray(),"broken.json" to byteArrayOf(0))){
                    zip.putNextEntry(java.util.zip.ZipEntry(name));zip.write(body);zip.closeEntry()
                }
            }
            val issues=mutableListOf<String>();val cards=readCardArchive(bytes.toByteArray().inputStream(),dir,issues)
            assertEquals(3,cards.size);assertEquals(1,issues.size)
            assertTrue(cards[0].avatar!!.readBytes().contentEquals(avatar));assertEquals("签名",cards[0].bio)
            assertEquals("",cards[1].bio);assertEquals("作者说明",cards[1].card.notes);assertEquals("同名签名",cards[2].bio)
        }finally{dir.deleteRecursively()}
    }
    @Test fun editsFollowCardsAndInvalidPageBlocksSaving(){
        val batch=RoleCardBatch()
        val source=File.createTempFile("role-draft",".json")
        try {
            val raw="""{"spec":"chara_card_v3","data":{"name":"同名","description":"设定","first_mes":"你好"}}"""
            source.writeText(raw)
            repeat(109){batch.pages.add(CardDraft("$it.json",parseCharacterCard(raw),source))}
            batch.page(1);batch.pages[1].name="改名";batch.page(0);batch.remove()
            assertEquals("改名",batch.pages[0].name)
            assertEquals(raw,batch.pages[0].conversation("dialogue").sourceCardJson)
            batch.pages[35].name=" ";batch.submit({_,_->fail("invalid draft saved")},{_,_->fail()})
            assertEquals(35,batch.index);assertEquals(108,batch.pages.size)
            batch.cancel();assertTrue(batch.pages.isEmpty())
        }finally{source.delete()}
    }
    @Test fun transferAssistantBypassesCustomRoleScopeAndNullSignatureStaysEmpty(){
        val scoped=SyncScope(
            phone=SyncSelection(roles=setOf("only-role")),
            desktop=SyncSelection(roles=setOf("only-role"))
        )
        assertTrue(scoped.allowsFile("phone",TRANSFER_ID))
        assertTrue(scoped.allowsFile("desktop",TRANSFER_ID))
        assertFalse(scoped.allowsFile("phone","other-role"))
        val raw="""{"spec":"chara_card_v3","data":{"name":"测试","description":"设定","extensions":{"kivotos":{"signature":null}}}}"""
        val source=File.createTempFile("role-null-sig",".json")
        try{
            source.writeText(raw)
            val draft=CardDraft("null.json",parseCharacterCard(raw),source)
            assertEquals("",draft.bio)
        }finally{source.delete()}
    }
    @Test fun archiveIgnoresMacOsMetadataInEntryCap(){
        val dir=java.nio.file.Files.createTempDirectory("cards-mac").toFile()
        try{
            val raw="""{"spec":"chara_card_v3","data":{"name":"角色","description":"设定"}}""".toByteArray()
            val bytes=java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(bytes).use{zip->
                repeat(700){i->
                    zip.putNextEntry(java.util.zip.ZipEntry("__MACOSX/._item_$i.json"))
                    zip.write(byteArrayOf(1,2,3))
                    zip.closeEntry()
                }
                zip.putNextEntry(java.util.zip.ZipEntry("valid/card.json"))
                zip.write(raw)
                zip.closeEntry()
            }
            val issues=mutableListOf<String>()
            val cards=readCardArchive(bytes.toByteArray().inputStream(),dir,issues)
            assertEquals(1,cards.size)
            assertTrue(issues.isEmpty())
        }finally{dir.deleteRecursively()}
    }
}
