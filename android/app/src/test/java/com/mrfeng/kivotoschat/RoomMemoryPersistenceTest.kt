package com.mrfeng.kivotoschat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class RoomMemoryPersistenceTest {
    @Test fun realAtomicSaveAndReloadContainSameSynchronizedCopies()=runBlocking{
        val context=RuntimeEnvironment.getApplication();val store=ChatStore(context)
        val text="普拉娜说下次一起喝茶";val message=ChatMessage(id="shared",text=text,mine=false,time=2000,mode="story")
        val c=Conversation(id="room",name="世界",persona="",mode="story",messages=listOf(message),interaction=InteractionSettings(kind="world",enabled=true,syncToRoles=true,syncSince=1000,actors=listOf(InteractionActor("a","a","")),memories=listOf(InteractionMemory(message.id,researchHash(text.toByteArray()),listOf("a"),text))))
        val rows=listOf(Conversation(id="a",name="a",persona=""),c)
        store.save(rows);val loaded=store.load()
        assertEquals(projectedMessages(context,rows),loaded);assertEquals(1,loaded.first().memories.size)
        val old=loaded.first().memories;store.save(loaded.map{if(it.id==c.id)it.copy(interaction=it.interaction.copy(syncToRoles=false))else it})
        assertEquals(old,store.load().first().memories)
    }
}
