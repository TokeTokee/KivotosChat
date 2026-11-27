package com.mrfeng.kivotoschat

import org.junit.Test
import org.junit.Assert.*
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.IOException
import java.security.MessageDigest

class ResourceCapacityTest{
    @Test fun downloadedOriginalIsRegisteredOnlyWhenItsHashMatches(){
        val s=ResourceFileStore(folder.newFolder())
        val bytes="name,value\nA,10".toByteArray()
        val stage=folder.newFile().apply{writeBytes(bytes)}
        val hash=researchHash(bytes)
        val row=s.acceptDownload("sample.csv",stage,bytes.size.toLong(),hash,ResourceCapacity()){}
        assertFalse(stage.exists())
        assertEquals(row,s.list().single())
        assertArrayEquals(bytes,s.file(row).readBytes())
        val corrupt=folder.newFile().apply{writeBytes(bytes.copyOf().apply{this[0]=0})}
        assertThrows(Exception::class.java){
            s.acceptDownload("sample.csv",corrupt,bytes.size.toLong(),hash,ResourceCapacity()){}
        }
        assertFalse(corrupt.exists())
        assertEquals(listOf(row),s.list())
    }
    @get:Rule val folder=TemporaryFolder()
    private fun store()=ResourceFileStore(folder.newFolder())
    private val plenty={1024L*MIB}
    @Test fun defaultFileLimitIs512MBAndTenGBUsesLong(){assertEquals(512L,ResourceCapacity().fileMB);assertEquals(10737418240L,ResourceCapacity(fileMB=10240).checked().fileMB*MIB)}
    @Test fun limitRelationshipsRejectImpossibleSettings(){for(v in listOf(ResourceCapacity(fileMB=10241),ResourceCapacity(fileMB=512,cacheMB=1),ResourceCapacity(textChars=1000001),ResourceCapacity(officeMB=513),ResourceCapacity(queueChars=6000)))assertThrows(Exception::class.java){v.checked()}}
    @Test fun originalIsStreamedAndHashIsVerified(){val s=store();val bytes=ByteArray(3*1024*1024){(it%251).toByte()};var chunk=0;val input=object:ByteArrayInputStream(bytes){override fun read(b:ByteArray,off:Int,len:Int):Int{chunk=maxOf(chunk,len);return super.read(b,off,len)}};val row=s.import("大数据.csv",input,ResourceCapacity(),plenty);assertTrue(chunk<=65536);assertEquals(bytes.size.toLong(),row.size);assertArrayEquals(bytes,s.file(row).readBytes());assertEquals(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)},row.hash);assertEquals(row,s.list().single())}
    @Test fun overflowDoesNotLeavePartialOrMetadata(){val root=folder.newFolder();val s=ResourceFileStore(root);assertThrows(Exception::class.java){s.import("a.txt",ByteArrayInputStream(ByteArray(1024*1024+1)),ResourceCapacity(fileMB=1),plenty)};assertTrue(root.listFiles().orEmpty().isEmpty())}
    @Test fun insufficientFreeDiskDoesNotKeepPartial(){val root=folder.newFolder();assertThrows(Exception::class.java){ResourceFileStore(root).import("a.txt",ByteArrayInputStream(byteArrayOf(1)),ResourceCapacity(),{1024})};assertTrue(root.listFiles().orEmpty().isEmpty())}
    @Test fun readErrorsDoNotLeaveUnknownFile(){val root=folder.newFolder();val input=object:InputStream(){override fun read():Int=throw IOException("broken")};assertThrows(Exception::class.java){ResourceFileStore(root).import("a.txt",input,ResourceCapacity(),plenty)};assertTrue(root.listFiles().orEmpty().isEmpty())}
    @Test fun cancellationCleansPartial(){val root=folder.newFolder();assertThrows(Exception::class.java){ResourceFileStore(root).import("a.txt",ByteArrayInputStream(ByteArray(10)),ResourceCapacity(),plenty){throw java.util.concurrent.CancellationException()}};assertTrue(root.listFiles().orEmpty().isEmpty())}
    @Test fun deleteOnlyTheSelectedOriginal(){val s=store();val a=s.import("a.txt",ByteArrayInputStream(byteArrayOf(1)),ResourceCapacity(),plenty);val b=s.import("b.txt",ByteArrayInputStream(byteArrayOf(2)),ResourceCapacity(),plenty);s.remove(a);assertEquals(listOf(b),s.list())}
    @Test fun metadataCannotEscapeManagedDirectory(){val s=store();assertThrows(Exception::class.java){s.file(LocalResourceFile("../outside","a",1,"",0))}}
    @Test fun windowMarksPartialAndCanReadNextWithoutLosingData(){val s=store();val source="ABCDEFG".repeat(5000);val row=s.import("a.txt",ByteArrayInputStream(source.toByteArray()),ResourceCapacity(),plenty);val first=resourceTextWindow(row,s.file(row),0,8000);assertTrue(first.partial);assertEquals(8000L,first.next);assertTrue(first.attachment.text.endsWith(source.take(8000)));assertTrue(first.attachment.text.contains("不能声称读取全文"));val second=resourceTextWindow(row,s.file(row),first.next!!,8000);assertTrue(second.attachment.text.endsWith(source.substring(8000,16000)))}
    @Test fun finalWindowIsExplicitlyComplete(){val s=store();val row=s.import("a.txt",ByteArrayInputStream("中文内容".toByteArray()),ResourceCapacity(),plenty);val w=resourceTextWindow(row,s.file(row),0,8000);assertFalse(w.partial);assertNull(w.next);assertTrue(w.attachment.text.contains("正文已读完"))}
    @Test fun emojiIsNotSplitAtWindowBoundary(){val s=store();val text="a".repeat(7999)+"😀尾巴";val row=s.import("a.txt",ByteArrayInputStream(text.toByteArray()),ResourceCapacity(),plenty);val w=resourceTextWindow(row,s.file(row),0,8000);assertEquals(7999L,w.next);assertTrue(resourceTextWindow(row,s.file(row),w.next!!,8000).attachment.text.endsWith("😀尾巴"))}
    @Test fun invalidUtf8AndBinaryCannotBecomeFakeText(){val s=store();val row=s.import("a.txt",ByteArrayInputStream(byteArrayOf(0xC3.toByte(),0x28)),ResourceCapacity(),plenty);assertThrows(Exception::class.java){resourceTextWindow(row,s.file(row),0,8000)}}
    @Test fun persistedAttachmentsSurviveReducingCurrentImportQuota(){val a=ChatAttachment("big.txt","x".repeat(40000));val parsed=chatAttachmentsFromJson(chatAttachmentsJson(listOf(a)));assertEquals(a,parsed.single());assertThrows(Exception::class.java){validateChatAttachments(parsed,maxChars=6000)}}
    @Test fun largerContextBudgetSurvivesPersistence(){val c=Conversation(name="test",persona="",contextBudgetChars=512000);assertEquals(512000,conversationsFromJson(conversationsToJson(listOf(c))).single().contextBudgetChars)}
    @Test fun confirmedLargeAttachmentHasEnoughHistoryBudget(){val f=ChatAttachment("a.txt","x".repeat(32000));val budget=resourceAttachmentContextBudget(16000,listOf(f));assertTrue(budget>32000);assertEquals(512000,resourceAttachmentContextBudget(512000,listOf(f)))}
    @Test fun cleanupRemovesExtractsAndInterruptedImportsButKeepsRegisteredOriginal(){
        val root=folder.newFolder()
        val store=ResourceFileStore(root)
        val row=store.import("a.txt",ByteArrayInputStream(byteArrayOf(1)),ResourceCapacity(),plenty)
        val derived=store.derive(row,ResourceCapacity()){"text"}
        java.io.File(root,"${java.util.UUID.randomUUID()}.part").writeText("partial")
        assertEquals(CacheCleanup(2,11),store.clearDerivedCache())
        assertFalse(derived.exists())
        assertEquals(row,store.list().single())
        assertEquals(CacheCleanup(),store.clearDerivedCache())
    }

    @Test fun selectingTheSameOriginalKeepsItsExistingResumeId(){
        val store=store()
        val bytes=byteArrayOf(1,2,3)
        val original=store.import("a.txt",bytes.inputStream(),ResourceCapacity(),plenty)
        assertEquals(original,store.import("a.txt",bytes.inputStream(),ResourceCapacity(),plenty,reuseIdentical=true))
        assertEquals(listOf(original),store.list())
    }
}
