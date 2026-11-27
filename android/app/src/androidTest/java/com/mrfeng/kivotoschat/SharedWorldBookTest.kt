package com.mrfeng.kivotoschat

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class SharedWorldBookTest {
    @Test fun legacyGroupIsSharedWithinItsWorldAndTheRoomSwitchAppliesToCloudAndChat(){
        val target=InstrumentationRegistry.getInstrumentation().targetContext
        val testId=UUID.randomUUID().toString()
        val ctx=object:ContextWrapper(target){
            override fun getSharedPreferences(name:String,mode:Int)=target.getSharedPreferences(testId+name,Context.MODE_PRIVATE)
        }
        val entry=WorldEntry(id="lore-test",title="共享地点",content="星云图书馆",constant=true)
        val room=Conversation(name="学生",persona="")
        val group=Conversation(name="群聊",persona="",members=listOf(GroupMember(room.id,room.name,"")),worldBook=WorldBook(entries=listOf(entry)))
        DeviceContinuity.load(ctx)
        try{
            DeviceContinuity.migrateGroupBooks(ctx,listOf(room,group))
            assertEquals(listOf(entry.id),matchWorldBook(room).selected.map{it.id})
            assertEquals(1,matchWorldBook(group).selected.size)
            assertEquals(entry.content,worldBookForCloud(room).entries.single().content)
            val off=room.copy(worldBook=WorldBook(enabled=false))
            assertTrue(matchWorldBook(off).selected.isEmpty())
            assertTrue(worldBookForCloud(off).entries.isEmpty())
            assertTrue(matchWorldBook(room.copy(worldline=Worldline(id="other"))).selected.isEmpty())
            DeviceContinuity.save(ctx,emptyMap())
            DeviceContinuity.migrateGroupBooks(ctx,listOf(room,group))
            assertTrue(sharedWorldEntries(room).isEmpty())
        }finally{DeviceContinuity.load(target)}
    }
}
