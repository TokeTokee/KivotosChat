package com.mrfeng.kivotoschat

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class StageLibraryTest {
    private val app:Context get()=RuntimeEnvironment.getApplication()

    @Test fun presetBindingsAndAllLocalMediaResolveOffline(){
        val pack=StageLibrary.packs(app).single{it.id=="kivo-vol1"}
        assertEquals(20,pack.people.size)
        val actor=Conversation(name="天童爱丽丝（Aris）",persona="")
        assertEquals("天童爱丽丝",StageLibrary.bound(app,actor)?.name)
        assertNull(StageLibrary.bound(app,actor.copy(stagePreset="-")))
        assertEquals("天童凯伊",StageLibrary.bound(app,actor.copy(stagePreset="kivo-vol1/kivo-518"))?.name)
        pack.people.flatMap{it.outfits}.forEach{o->
            assertTrue(o.moods.keys.containsAll(stageMoods.keys))
            o.moods.values.forEach{file->app.assets.open("stage-library/"+file).use{assertTrue(it.readBytes().size>50)}}
        }
        for(m in pack.shared)app.assets.open("stage-library/"+m.file).use{assertTrue(it.readBytes().size>50)}
        assertEquals("background",StageLibrary.resolve(app,actor.id,"咖啡厅门口","background")?.kind)
    }

    @Test fun onlyDeliveredEvidenceAndPresentPartiesBecomeCandidates(){
        val actor=Conversation(id="actor",name="向导",persona="")
        val other=Conversation(id="guest",name="同伴",persona="")
        val cast=listOf(actor,other)
        val f=StageFrame("图书馆","library","向导","calm","同伴到了。","明天帮你还书。",emptyList(),listOf("向导","同伴"),true,
            StageEvent("promise","明天帮你还书。","",""))
        val r=stageReview(f,actor,cast,actor,cast,"revision")!!
        assertEquals(setOf("actor","guest"),r.witnesses)
        assertEquals("proposed",r.state)
        assertNull(stageReview(f.copy(line="今天先回去。"),actor,cast,actor,cast,"revision"))
        val pair=f.copy(event=StageEvent("relationship","同伴到了。","同伴","搭档"))
        assertEquals("guest",stageReview(pair,actor,cast,actor,cast,"revision")?.relation?.second)
        assertNull(stageReview(pair.copy(onStage=listOf("向导")),actor,cast,actor,cast,"revision"))
    }

    @Test fun importPreviewCanBeCancelledAndConfirmedPackResolvesByStableId(){
        val file=File.createTempFile("stage-pack",".zip",app.cacheDir)
        val id="qa-"+java.util.UUID.randomUUID().toString().take(8)
        val manifest="""{"format":1,"id":"$id","title":"测试包","shared":[],"characters":[{"id":"guest","name":"客人","outfits":[{"name":"校服","moods":{"calm":"portrait.webp"}}]}]}"""
        java.util.zip.ZipOutputStream(file.outputStream()).use{zip->
            zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"));zip.write(manifest.toByteArray());zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("portrait.webp"));app.assets.open("stage-library/portraits/104/0-0.webp").use{it.copyTo(zip)};zip.closeEntry()
        }
        val role=Conversation(name="自定义角色",persona="",stagePreset=id+"/guest")
        val draft=StageLibrary.inspect(app,Uri.fromFile(file));assertNull(StageLibrary.bound(app,role));draft.folder!!.deleteRecursively()
        StageLibrary.install(app,StageLibrary.inspect(app,Uri.fromFile(file)))
        val preset=StageLibrary.bound(app,role)!!;assertEquals("客人",preset.name)
        assertTrue(File(preset.folder,preset.outfits.first().moods.getValue("calm")).length()>0)
    }

    @Test fun incompletePackIsRejectedBeforeInstallation(){
        val file=File.createTempFile("stagepack",".zip",app.cacheDir)
        java.util.zip.ZipOutputStream(file.outputStream()).use{z->
            z.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            app.assets.open("stage-library/manifest.json").use{it.copyTo(z)};z.closeEntry()
        }
        assertTrue(runCatching{StageLibrary.inspect(app,Uri.fromFile(file))}.isFailure)
        assertEquals(20,StageLibrary.packs(app).single{it.id=="kivo-vol1"}.people.size)
    }
}
