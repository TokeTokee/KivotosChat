package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeviceSyncExperienceTest {
    @Test fun socialExchangeKeepsIndependentCommentsAndLocalReplyTargets() {
        val post = RoleMoment("一条动态",time=1,id="post",comments=listOf("原评论"),userCommentInfo=mapOf(0 to UserMomentComment(4,syncId="a")))
        val initial = DeviceRows(emptyList(),emptyList(),mapOf("base" to listOf(post)))
        val reply = JSONObject().put("id","b").put("author","local-user").put("name","我")
            .put("text","另一台电脑的回复").put("time",3L).put("replyTo","a")
        val changes = listOf(SyncEvent("comment/base/local-user/post/b",12,"desktop",reply))
        val result = mergeDeviceRows(initial,changes,JSONObject())
        val updated = result.userPosts.getValue("base").single()
        assertEquals(listOf("另一台电脑的回复","原评论"),updated.comments)
        assertEquals(1,updated.userCommentInfo.getValue(0).targetUserIndex)
        assertEquals(updated,mergeDeviceRows(result,changes,JSONObject()).userPosts.getValue("base").single())
    }
    @Test fun bluetoothBackupUsesOnlyItsLocalSubnet() {
        val phone = byteArrayOf(10, 7, 4, 1)
        assertTrue(sameDeviceSubnet(phone, byteArrayOf(10, 7, 4, 77), 25))
        assertFalse(sameDeviceSubnet(phone, byteArrayOf(10, 7, 4, -64), 25))
        assertFalse(sameDeviceSubnet(phone, phone, 0))
        assertFalse(sameDeviceSubnet(phone, ByteArray(16), 24))
        assertTrue(DeviceSyncReport(route = "pan").text().contains("蓝牙 PAN 已连接"))
    }

    @Test fun connectionInfoRoundTripContainsNoCloudCredentials() {
        val settings = DeviceSyncSettings(tier = 3, code = "ab".repeat(32), desktop = "172.29.105.141:18766", server = "https://example.test", token = "secret")
        val info = deviceConnectionInfo(settings)
        val parsed = parseDeviceConnectionInfo(" $info\n")
        assertEquals(settings.code, parsed.code)
        assertEquals(settings.desktop, parsed.address)
        assertFalse(info.contains("secret"))
        assertFalse(info.contains("example.test"))
        assertThrows(IllegalArgumentException::class.java) { parseDeviceConnectionInfo("$info&code=${settings.code}") }
        assertThrows(IllegalArgumentException::class.java) { parseDeviceConnectionInfo(info.replace("v=1", "v=2")) }
    }
    @Test fun externalAndMalformedAddressesCannotBecomePairingTargets() {
        for (address in listOf("8.8.8.8:18766", "192.168.0.1:80", "192.168.0.999:18766", "172.32.1.1:18766", "example.test:18766")) {
            assertThrows(Exception::class.java) { deviceConnectionInfo(DeviceSyncSettings(code = "a".repeat(64), desktop = address)) }
        }
        val link = deviceConnectionInfo(DeviceSyncSettings(code = "a".repeat(64), desktop = "192.168.1.8"))
        for (value in listOf(link + "#frag", link.replace("//pair", "//pair/path"), link.dropLast(1)))
            assertThrows(Exception::class.java) { parseDeviceConnectionInfo(value) }
    }
    @Test fun pendingFilesNeverAppearAsFullySynchronized() {
        val report = DeviceSyncReport(at = 1, route = "wifi", files = 2)
        assertTrue(report.text().contains("2 个文件"))
        assertFalse(report.text().contains("已同步"))
        assertFalse(report.copy(files = 0, route = "waiting").text().contains("已同步"))
        assertTrue(report.copy(files = 0).text().contains("当前队列已同步"))
    }
    @Test fun repeatedStatusIsDeduplicatedButChangesAreKept() {
        val row = DeviceSyncReport(at = 1000, route = "wifi")
        val old = listOf(row)
        assertSame(old, appendDeviceReport(old, row.copy(at = 2000)))
        assertEquals(2, appendDeviceReport(old, row.copy(at = 2000, files = 1)).size)
        assertEquals(2, appendDeviceReport(old, row.copy(at = 62000)).size)
        assertEquals(40, appendDeviceReport(List(40) { row.copy(at = it.toLong()) }, row.copy(at = 62000)).size)
    }
    @Test fun logsCannotEchoSecretsFromNetworkErrors() {
        for (message in listOf("https://host?token=SECRET", "401 SECRET", "配对 SECRET", "文件 SECRET"))
            assertFalse(deviceSyncProblem(Exception(message)).contains("SECRET"))
        assertEquals(listOf(5000L, 10000L, 20000L, 40000L, 60000L, 60000L), (1..6).map(::deviceSyncBackoff))
    }
    @Test fun pauseRevokesPendingRequestAndResumeKeepsSavedBlockOffset() {
        val old = java.util.UUID.randomUUID().toString()
        val row = JSONObject().put("owner", "desktop").put("wanted", old).put("offset", 524288)
        setDeviceDownloadPaused(row, true)
        assertFalse(row.has("wanted"))
        assertTrue(deviceTransferOrder(listOf(row)).isEmpty())
        setDeviceDownloadPaused(row, false)
        assertNotEquals(old, row.getString("wanted"))
        assertEquals(524288, row.getInt("offset"))
        assertEquals(1, deviceTransferOrder(listOf(row)).size)
    }
    @Test fun uploadsAndDownloadsShareTurns() {
        val a = JSONObject().put("id", "a").put("owner", "android").put("demand", JSONObject()).put("servedAt", 20)
        val b = JSONObject().put("id", "b").put("owner", "desktop").put("wanted", "request").put("servedAt", 10)
        assertEquals(listOf("b", "a"), deviceTransferOrder(listOf(a,b)).map { it.getString("id") })
        b.put("servedAt", 30)
        assertEquals(listOf("a", "b"), deviceTransferOrder(listOf(a,b)).map { it.getString("id") })
    }
    @Test fun importPreviewDoesNotModifyExistingConversationsOrOverwriteEdits() {
        val room = Conversation(id = "abc", name = "本机名字", persona = "测试")
        val old = DeviceRows(listOf(room), emptyList())
        val events = listOf(
            SyncEvent("room/abc", 1, "desktop", JSONObject().put("id", "abc").put("world", "base").put("name", "其他名字")),
            SyncEvent("message/abc/m1", 1, "desktop", JSONObject().put("id", "m1").put("mode", "dialogue").put("mine", true).put("text", "新消息").put("time", 1)))
        val preview = previewDeviceImport(old, events)
        assertEquals(1, preview.added)
        assertEquals(1, preview.kept)
        assertEquals(listOf(0,0,1,0,0,0,0,0,0), preview.counts)
        assertEquals("本机名字", old.room.single().name)
        assertTrue(old.room.single().messages.isEmpty())
        assertThrows(Exception::class.java) {
            previewDeviceImport(old, listOf(SyncEvent("room/unknown", 1, "desktop", JSONObject().put("id", "unknown").put("world", "missing").put("name", "无效"))))
        }
    }
}
