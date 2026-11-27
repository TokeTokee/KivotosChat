package com.mrfeng.kivotoschat

import com.github.junrar.Archive
import com.github.junrar.ArchiveOptions
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

internal val archiveExtensions = setOf("zip", "7z", "rar")
internal fun isDocumentArchive(name: String) = name.substringAfterLast('.').lowercase() in archiveExtensions

internal data class ArchiveMember(val path: String, val size: Long)
private data class ReadableArchiveMember(val row: ArchiveMember, val open: () -> InputStream)

private fun <T> withDocumentArchive(
    file: File, name: String, capacity: ResourceCapacity, block: (List<ReadableArchiveMember>) -> T
): T {
    fun accept(rows: Sequence<ReadableArchiveMember>): T {
        val seen = hashSetOf<String>()
        val members = rows.map { member ->
            val path = member.row.path
            require(seen.size < 100000 && path.length in 1..1024 &&
                !path.startsWith('/') && path.none { it.isISOControl() || it == ':' || it.code == 92 } &&
                path.split('/').none { it in setOf("", ".", "..") } && seen.add(path)
            ) { "压缩包含无效路径、重复成员或项目过多。" }
            member
        }.filter { it.row.size > 0 && supportedDocumentName(it.row.path.substringAfterLast('/')) }.toList()
        return block(members)
    }
    val memoryKiB = capacity.officeMB.coerceAtMost(128) * 1024
    return when (name.substringAfterLast('.').lowercase()) {
        "zip" -> ZipFile(file).use { archive ->
            accept(archive.entries().asSequence().filterNot { it.isDirectory }.map { entry ->
                ReadableArchiveMember(ArchiveMember(entry.name, entry.size)) { archive.getInputStream(entry) }
            })
        }
        "7z" -> SevenZFile.builder().setFile(file).setMaxMemoryLimitKiB(memoryKiB).get().use { archive ->
            accept(archive.entries.asSequence().filter { !it.isDirectory && it.hasStream() }.map { entry ->
                ReadableArchiveMember(ArchiveMember(entry.name.orEmpty(), entry.size)) { archive.getInputStream(entry) }
            })
        }
        "rar" -> Archive(file, ArchiveOptions.builder().maxDictionarySize(memoryKiB.toLong() * 1024).build()).use { archive ->
            require(!archive.isEncrypted) { "此 RAR 已加密，请先解锁。" }
            accept(archive.fileHeaders.asSequence().filter { entry ->
                !entry.isDirectory && !entry.isEncrypted && !entry.isSplitBefore && !entry.isSplitAfter && !entry.isUnpSizeUnknown
            }.map { entry ->
                ReadableArchiveMember(ArchiveMember(entry.fileName.replace('\\', '/'), entry.fullUnpackSize)) {
                    archive.getInputStream(entry)
                }
            })
        }
        else -> error("不支持此压缩包格式。")
    }
}

internal fun archiveMembers(file: File, name: String, capacity: ResourceCapacity): List<ArchiveMember> =
    withDocumentArchive(file, name, capacity) { entries -> entries.map { it.row }.sortedBy { it.path } }

internal fun importArchiveMember(
    store: ResourceFileStore, archive: LocalResourceFile, path: String, capacity: ResourceCapacity,
    checkActive: () -> Unit = {}
): LocalResourceFile = withDocumentArchive(store.file(archive), archive.name, capacity) { entries ->
    val member = entries.firstOrNull { it.row.path == path } ?: error("该成员无法读取。")
    require(member.row.size in 1..capacity.fileMB * MIB) { "压缩包成员超过单文件容量。" }
    val leaf = path.substringAfterLast('/')
    val name = if (leaf.length <= 116) leaf else leaf.substringBeforeLast('.').take(80) + "." + leaf.substringAfterLast('.').take(20)
    val copy = member.open().use { input ->
        store.import(name, input, capacity, progress = { size ->
            checkActive()
            require(size <= member.row.size) { "成员实际大小超出目录记录。" }
        })
    }
    if (copy.size != member.row.size) {
        store.remove(copy)
        error("成员实际大小与目录记录不一致。")
    }
    copy
}

internal fun archiveSourceWindow(
    window: ResourceTextWindow, root: LocalResourceFile, paths: List<String>
): ResourceTextWindow = window.copy(attachment = window.attachment.copy(
    text = "[压缩包来源 ${root.name} / ${paths.joinToString(" → ")} · SHA256 ${root.hash}]\n" + window.attachment.text
))
