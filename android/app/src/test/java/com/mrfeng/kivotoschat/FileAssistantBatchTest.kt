package com.mrfeng.kivotoschat

import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileAssistantBatchTest {
    @get:Rule val temp = TemporaryFolder()
    private val capacity = ResourceCapacity()

    @Test fun actualNestedArchiveKeepsFullSourceChain() {
        val text = temp.newFile("chapter.txt").apply { writeText("乙方库存计划") }
        val inner = temp.newFile("docs.7z")
        SevenZOutputFile(inner).use { archive ->
            archive.putArchiveEntry(archive.createArchiveEntry(text, "reports/chapter.txt"))
            text.inputStream().use { archive.write(it) }
            archive.closeArchiveEntry()
        }
        val outer = temp.newFile("outer.zip")
        ZipOutputStream(outer.outputStream()).use { archive ->
            archive.putNextEntry(ZipEntry("more/docs.7z"))
            inner.inputStream().use { it.copyTo(archive) }
            archive.closeEntry()
        }
        val store = ResourceFileStore(temp.newFolder("store"))
        val root = outer.inputStream().use { store.import(outer.name, it, capacity) }
        assertEquals(listOf("more/docs.7z"), archiveMembers(store.file(root), root.name, capacity).map { it.path })
        val level = importArchiveMember(store, root, "more/docs.7z", capacity)
        val member = importArchiveMember(store, level, "reports/chapter.txt", capacity)
        val window = archiveSourceWindow(documentTextWindow(member, store.file(member), 0, 100), root,
            listOf("more/docs.7z","reports/chapter.txt"))
        assertTrue(window.attachment.text.contains("outer.zip / more/docs.7z → reports/chapter.txt"))
        assertTrue(window.attachment.text.endsWith("乙方库存计划"))
    }

    @Test fun actualRar5MembersCanBeReadWithoutExtractingAWholeDirectory() {
        // Upstream Junrar v8.1.2 test fixture src/test/resources/com/github/junrar/rar5.rar.
        val sample = File("src/test/resources/file-assistant-rar5.rar")
        val store = ResourceFileStore(temp.newFolder("rar-store"))
        val root = sample.inputStream().use { store.import("sample.rar", it, capacity) }
        val rows = archiveMembers(store.file(root), root.name, capacity)
        assertEquals(listOf("FILE1.TXT", "FILE2.TXT"), rows.map { it.path })
        val member = importArchiveMember(store, root, rows.first().path, capacity)
        assertEquals(rows.first().size, member.size)
        assertTrue(documentTextWindow(member, store.file(member), 0, 100).attachment.text.isNotBlank())
        assertEquals(2, store.list().size)
    }

    @Test fun unsafeArchivePathIsRejected() {
        val file = temp.newFile("bad.zip")
        ZipOutputStream(file.outputStream()).use { archive ->
            archive.putNextEntry(ZipEntry("../outside.txt"))
            archive.write(byteArrayOf(1))
            archive.closeEntry()
        }
        assertThrows(IllegalArgumentException::class.java) { archiveMembers(file, file.name, capacity) }
    }

    @Test fun stoppedAfterFirstSegmentResumesWithoutReadingOrRequestingItAgain() = runBlocking {
        var state = LongDocumentProgress()
        val reads = mutableListOf<Long>()
        suspend fun read(offset: Long): ResourceTextWindow {
            reads += offset
            return ResourceTextWindow(ChatAttachment("a.txt","[页源 $offset]\n片段 $offset"),offset,
                if (offset == 0L) 50L else null,offset == 0L)
        }
        try {
            analyzeDocumentSegments("找风险",state,::read,{ messages ->
                if (messages.last().content.contains("[D2]")) throw IOException("offline")
                "第一段要点"
            }) { state = it }
            fail("expected exception")
        } catch (_: IOException) { }
        assertEquals(50L,state.next)
        analyzeDocumentSegments("找风险",state,::read,{ messages ->
            if (messages.last().content.contains("覆盖")) "汇总引用 [D1] 和 [D2]" else "第二段要点"
        }) { state = it }
        assertEquals(listOf(0L,50L,50L),reads)
        assertTrue(state.result.contains("分段读取到文件末尾"))
        assertTrue(state.result.contains("[D2] [页源 50]"))
    }
}
