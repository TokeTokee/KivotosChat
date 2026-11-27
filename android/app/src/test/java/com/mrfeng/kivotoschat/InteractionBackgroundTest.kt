package com.mrfeng.kivotoschat

import android.app.NotificationManager
import android.content.ComponentName
import android.content.pm.PackageManager
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class InteractionBackgroundTest {
    @Before fun reset(){val c=RuntimeEnvironment.getApplication();InteractionBackground.clear(c);InteractionBackground.running=false;InteractionBackground.restarting=false}
    @Test fun backgroundSessionsHaveTheirOwnNonexportedService(){val c=RuntimeEnvironment.getApplication();val info=c.packageManager.getServiceInfo(ComponentName(c,InteractionBackgroundService::class.java),0);assertFalse(info.exported);val permissions=c.packageManager.getPackageInfo(c.packageName,PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty();assertTrue("android.permission.FOREGROUND_SERVICE_SPECIAL_USE" in permissions)}
    @Test fun serviceLeasePersistsAndIsScopedToEachOwner(){val c=RuntimeEnvironment.getApplication();assertTrue(InteractionBackground.join(c,"first"));assertTrue(InteractionBackground.join(c,"second"));InteractionBackground.leave(c,"first");assertEquals(setOf("second"),InteractionBackground.owners(c));InteractionBackground.leave(c,"second");assertTrue(InteractionBackground.owners(c).isEmpty())}
    @Test fun stopAllClearsAllPersistedSessionIntent(){val c=RuntimeEnvironment.getApplication();InteractionBackground.join(c,"one");InteractionBackground.join(c,"two");InteractionBackground.clear(c);assertTrue(InteractionBackground.owners(c).isEmpty())}
    @Test fun RemovingAppFromRecentsClearsSessionIntent(){val c=RuntimeEnvironment.getApplication();InteractionBackground.join(c,"one");val service=Robolectric.buildService(InteractionBackgroundService::class.java).get();service.onTaskRemoved(null);assertTrue(InteractionBackground.owners(c).isEmpty())}
    @Test fun mentionNotificationCarriesExactMessageAndMode(){val c=RuntimeEnvironment.getApplication();val room=Conversation(id="room",name="朋友群",persona="");val message=ChatMessage(id="message-1",text="@老师 要喝什么？",mine=false,mode="dialogue",speaker="阿罗娜",mentionsUser=true);ChatNotifications.mention(c,room,message);val notifications=Shadows.shadowOf(c.getSystemService(NotificationManager::class.java)).allNotifications;assertEquals(1,notifications.size);val intent=Shadows.shadowOf(notifications.single().contentIntent).savedIntent;assertEquals("room",intent.getStringExtra("conversationId"));assertEquals("message-1",intent.getStringExtra("messageId"));assertEquals("dialogue",intent.getStringExtra("chatMode"))}
    @Test fun messageCardsShowEachCharactersLatestMessageAndNavigateToIt() {
        val context = RuntimeEnvironment.getApplication()
        val manager = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        fun send(role: String, name: String, mode: String, id: String, body: String, time: Long) {
            ChatNotifications.message(context, role, name, mode,
                listOf(ChatMessage(id=id, text=body, mine=false, mode=mode, time=time)))
        }
        send("role", "优香", "dialogue", "previous", "第一条", 1)
        send("other", "诺亚", "dialogue", "other-1", "另一位", 3)
        send("role", "优香", "story", "latest", "第二条", 4)

        fun card(name: String) = manager.allNotifications.single {
            it.extras.getCharSequence(android.app.Notification.EXTRA_TITLE) == name
        }
        fun anchor(card: android.app.Notification) = Shadows.shadowOf(card.contentIntent).savedIntent.getStringExtra("messageId")
        assertEquals(2, manager.allNotifications.size)
        val current = card("优香")
        assertNotNull(current.getLargeIcon())
        assertEquals("第二条", current.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT))
        assertEquals("story", Shadows.shadowOf(current.contentIntent).savedIntent.getStringExtra("chatMode"))
        assertEquals("latest", anchor(current))
        assertEquals("other-1", anchor(card("诺亚")))

        ChatNotifications.clearMessage(context, "role", "story")
        assertEquals("previous", anchor(card("优香")))
        assertEquals("other-1", anchor(card("诺亚")))
        ChatNotifications.clearMessage(context, "role", "dialogue")
        assertEquals(card("诺亚"), manager.allNotifications.single())
    }

    @Test fun groupSendersUseSeparateCardsAndCanBeClearedTogether() {
        val context = RuntimeEnvironment.getApplication()
        val manager = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        val room = Conversation(id = "group", name = "群", persona = "", members = listOf(
            GroupMember("a", "优香", "", ""), GroupMember("b", "诺亚", "", "")))
        fun bubble(id:String, name:String, speaker:String, time:Long) =
            ChatMessage(id=id,text=id,mine=false,mode="dialogue",speaker=name,speakerId=speaker,time=time)
        ChatNotifications.message(context, room.id, room.name, "dialogue", listOf(
            bubble("old", "优香", "a", 1), bubble("noa", "诺亚", "b", 1), bubble("new", "优香", "a", 1)), room)
        assertEquals(setOf("new", "noa"), manager.allNotifications.map {
            Shadows.shadowOf(it.contentIntent).savedIntent.getStringExtra("messageId")
        }.toSet())
        ChatNotifications.clearMessage(context, room.id, "dialogue")
        assertTrue(manager.allNotifications.isEmpty())
    }

    @Test fun oldReceiverSettingsDoNotEnableTheOngoingNotification() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("device-tier-v1", 0).edit().putInt("tier", 3).commit()
        val prefs = NtfyStore(context)
        prefs.prefs.edit().putBoolean("enabled", true).commit()
        assertFalse(prefs.enabled())
        prefs.setEnabled(true)
        assertTrue(NtfyStore(context).enabled())
        context.getSharedPreferences("device-tier-v1", 0).edit().putInt("tier", 2).commit()
        assertFalse(NtfyStore(context).enabled())
        assertTrue(prefs.prefs.getBoolean("realtime", false))
        prefs.setEnabled(false)
        assertFalse(NtfyStore(context).enabled())
    }

    @Test fun twoMentionsWithTheSameHashStillNavigateSeparately() {
        val context = RuntimeEnvironment.getApplication()
        val room = Conversation(id = "room", name = "群", persona = "")
        assertEquals("Aa".hashCode(), "BB".hashCode())
        for (id in listOf("Aa", "BB")) ChatNotifications.mention(context, room, ChatMessage(id = id, text = "@老师", mine = false))
        val manager = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        assertEquals(setOf("Aa", "BB"), manager.allNotifications.map { Shadows.shadowOf(it.contentIntent).savedIntent.getStringExtra("messageId") }.toSet())
        ChatNotifications.clearMention(context, "Aa")
        assertEquals("BB", Shadows.shadowOf(manager.allNotifications.single().contentIntent).savedIntent.getStringExtra("messageId"))
    }

    @Test fun markingMentionReadOnlyCancelsThatNotification(){val c=RuntimeEnvironment.getApplication();val room=Conversation(id="room",name="群",persona="");ChatNotifications.mention(c,room,ChatMessage(id="one",text="@老师",mine=false));ChatNotifications.mention(c,room,ChatMessage(id="two",text="@老师",mine=false));ChatNotifications.clearMention(c,"one");assertEquals(1,Shadows.shadowOf(c.getSystemService(NotificationManager::class.java)).allNotifications.size)}
}
