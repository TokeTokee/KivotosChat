package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class MessageDirectoryStoreTest {
    @Test fun hideOnlyCardAndRestoreOnNewIncomingOrOpeningContact() {
        val context=RuntimeEnvironment.getApplication()
        val c=Conversation(id="a",name="角色",persona="",messages=listOf(ChatMessage(id="old",text="旧记录",mine=false)))
        val store=MessageDirectoryStore(context)
        store.hide(c)
        assertTrue(MessageDirectoryStore(context).hidden(c))
        assertEquals("旧记录",c.messages.single().text)
        assertTrue(store.hidden(c.copy(messages=c.messages+ChatMessage(text="自己的话",mine=true))))
        assertFalse(store.hidden(c.copy(messages=c.messages+ChatMessage(id="new",text="主动联系",mine=false,status="proactive"))))
        store.restore(c.id);assertFalse(store.hidden(c))
    }
    @Test fun onlineSettingsSaveDoesNotChangeOfflineLimits() {
        val context=RuntimeEnvironment.getApplication();val legacy=OutreachStore(context)
        val offline=OutreachSettings(enabled=false,dailyLimit=3,maxUnanswered=1)
        legacy.save("a",offline)
        val online=OnlineOutreachStore(context)
        assertFalse(online.settings("a").enabled)
        online.save("a",online.settings("a").copy(enabled=true,minMinutes=1,maxMinutes=2))
        assertTrue(OnlineOutreachStore(context).settings("a").enabled)
        assertEquals(offline,legacy.settings("a"))
    }
}
