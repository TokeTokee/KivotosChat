package com.mrfeng.kivotoschat

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal data class WorkflowBundleMember(val name: String, val entry: String, val size: Int, val hash: String)
internal data class WorkflowBundle(val flowId: String, val members: List<WorkflowBundleMember>)

private val workflowBundleName = Regex("workflow-[0-9a-f]{8}\\.zip")
private val workflowMemberName = Regex("[\\p{L}\\p{N}_ ()-]{1,100}\\.(png|jpg|jpeg|txt|csv|json|docx|xlsx|pptx|pdf)")
private val bundleHash = Regex("[a-f0-9]{64}")

internal fun TransferFile.isWorkflowBundle() = workflowBundleName.matches(name) && size <= 17 * MIB

internal fun filterTransferFiles(files: List<TransferFile>, query: String, workflowsOnly: Boolean): List<TransferFile> {
    val key = query.trim()
    return files.filter { file ->
        (!workflowsOnly || file.isWorkflowBundle()) &&
            (key.isEmpty() || file.name.contains(key, ignoreCase = true) || file.id.startsWith(key, ignoreCase = true))
    }
}

internal fun inspectWorkflowBundle(file: File, expectedName: String, expectedHash: String): WorkflowBundle {
    require(workflowBundleName.matches(expectedName) && file.length() <= 17 * MIB) { "流程包名称或大小无效。" }
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        var count = input.read(buffer)
        while (count != -1) {
            digest.update(buffer, 0, count)
            count = input.read(buffer)
        }
    }
    require(digest.digest().joinToString("") { "%02x".format(it) } == expectedHash) { "流程包整包 SHA256 核对失败。" }
    return ZipFile(file).use { inspectWorkflowEntries(it, expectedName) }
}

private fun inspectWorkflowEntries(zip: ZipFile, expectedName: String): WorkflowBundle {
    val entries = zip.entries().asSequence().take(18).toList()
    val byName = entries.associateBy { it.name }
    val manifest = byName["kivotos-manifest.json"]
    require(entries.size in 2..17 && byName.size == entries.size && manifest != null &&
        manifest.size in 1L..32768L && entries.all { !it.isDirectory && it.method == ZipEntry.STORED }) {
        "流程包目录与格式不符。"
    }
    val info = JSONObject(zip.getInputStream(manifest).use { it.readNBytesCompat(32768) }.toString(Charsets.UTF_8))
    val flow = info.getString("flowId")
    val files = info.getJSONArray("files")
    require(info.getString("schema") == "kivotos-workflow-package-v1" &&
        UUID.fromString(flow).toString() == flow && expectedName == "workflow-${flow.take(8)}.zip" &&
        files.length() == entries.size - 1) { "原流程编号与来源清单不符。" }
    var total = 0L
    val members = List(files.length()) { index ->
        val item = files.getJSONObject(index)
        val name = item.getString("name")
        val entry = item.getString("entry")
        val size = item.getLong("size")
        val hash = item.getString("sha256")
        require(workflowMemberName.matches(name) && entry == (index + 1).toString().padStart(2, '0') + "-" + name &&
            size in 1..16 * MIB && byName[entry]?.size == size && bundleHash.matches(hash)) {
            "包内文件与来源清单不符。"
        }
        total += size
        require(total <= 16 * MIB) { "包内文件超过 16 MiB。" }
        WorkflowBundleMember(name, entry, size.toInt(), hash).also { verifiedWorkflowBytes(zip, it) }
    }
    return WorkflowBundle(flow, members)
}

internal fun readWorkflowMember(file: File, member: WorkflowBundleMember): ByteArray =
    ZipFile(file).use { verifiedWorkflowBytes(it, member) }

private fun verifiedWorkflowBytes(zip: ZipFile, member: WorkflowBundleMember): ByteArray {
    val entry = zip.getEntry(member.entry)
    require(entry != null && entry.method == ZipEntry.STORED && entry.size == member.size.toLong()) {
        "包内文件已变化。"
    }
    return zip.getInputStream(entry).use { it.readNBytesCompat(member.size) }.also {
        require(it.size == member.size && researchHash(it) == member.hash) { "包内文件 SHA256 核对失败。" }
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val bytes = ByteArray(limit)
    var offset = 0
    while (offset < limit) {
        val count = read(bytes, offset, limit - offset)
        if (count == -1) break
        offset += count
    }
    require(read() == -1) { "包内文件超过清单大小。" }
    return if (offset == limit) bytes else bytes.copyOf(offset)
}
