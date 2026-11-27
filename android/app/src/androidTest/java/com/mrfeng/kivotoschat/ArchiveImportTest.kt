package com.mrfeng.kivotoschat

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchiveImportTest {
    @Test fun offlineBuilderPackImportsWithOptionalFields() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val zip=File.createTempFile("role-builder-test", ".zip", ctx.cacheDir)
        try {
            inst.context.assets.open("packer-test.zip").use { src->zip.outputStream().use { out->src.copyTo(out) } }
            val pack=readRolePack(ctx,Uri.fromFile(zip))
            try {
                assertEquals(listOf("测试甲","测试乙"),pack.entries.map{it.card.name})
                assertEquals(listOf("自填简介","第二份"),pack.entries.map{it.bio})
                assertTrue(pack.entries.all{it.avatar.length()>0})
            } finally { pack.dir.deleteRecursively() }
        } finally { zip.delete() }
    }

    @Test fun deliveredPacksHavePlayableImagesAndReadableRoleCards(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val root=ctx.getExternalFilesDir(null)
        val stage=File(root,"atlas-test.zip");val roster=File(root,"roster-test.zip")
        assumeTrue(stage.isFile && roster.isFile)
        val pack=StageLibrary.inspect(ctx,Uri.fromFile(stage))
        try{
            assertTrue(pack.people.size>100)
            assertTrue(pack.shared.count{it.kind=="background"}>600)
            val actor=pack.people.first{it.name=="天童爱丽丝"}
            assertNotNull(StageLibrary.image(ctx,pack.folder,actor.outfits.first().moods.getValue("calm"),500))
            val street=pack.shared.first{it.kind=="background"}
            assertNotNull(StageLibrary.image(ctx,pack.folder,street.file,500))
            StageLibrary.install(ctx,pack)
            assertTrue(StageLibrary.packs(ctx).any{it.id==pack.id})
        }finally{pack.folder?.deleteRecursively()}
        val roles=readRolePack(ctx,Uri.fromFile(roster))
        try{
            assertTrue(roles.entries.size>100)
            val row=roles.entries.first{it.card.name=="天童爱丽丝"}
            assertTrue(row.avatar.isFile && row.bio.isNotBlank() && row.card.persona.isNotBlank())
            assertEquals(pack.id+"/kivo-108",row.preset)
            assertNotEquals(packedRoleId(roles.id,row.id,"base"),packedRoleId(roles.id,row.id,"another"))
            val store=object:ConversationStorage {
                var saved=listOf<Conversation>()
                override suspend fun load()=saved
                override suspend fun save(conversations:List<Conversation>){saved=conversations}
            }
            runBlocking {
                withTimeout(30000){withContext(Dispatchers.Main){
                    val vm=ChatViewModel(ctx,store)
                    while(!vm.loaded||vm.busy)delay(20)
                    assertEquals(1,vm.addPackedRoles(roles,setOf(row.id),vm.activeWorldline))
                    val saved=store.saved.first{it.name==row.card.name}
                    assertEquals(row.bio,saved.contactCard.introduction)
                    assertTrue(stickerFile(ctx,saved.avatarId)?.isFile==true)
                    assertEquals(row.card.sourceJson,saved.sourceCardJson)
                    assertEquals(row.preset,saved.stagePreset)
                    while(vm.busy)delay(10)
                    assertEquals(0,vm.addPackedRoles(roles,setOf(row.id),vm.activeWorldline))
                }}
            }
        }finally{roles.dir.deleteRecursively()}
    }
}
