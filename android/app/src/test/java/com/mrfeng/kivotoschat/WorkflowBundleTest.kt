package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WorkflowBundleTest {
    @get:Rule val temporary = TemporaryFolder()
    private val flow = "7fbcd401-0000-4000-8000-000000000001"
    private val name = "workflow-${flow.take(8)}.zip"
    private val csv = "名称,数值\nA,10\nB,20\n".toByteArray()
    private val entry = "01-汇总.csv"

    private fun fixture(memberHash: String = researchHash(csv)): java.io.File {
        val member = JSONObject().put("entry", entry).put("name", "汇总.csv")
            .put("size", csv.size).put("sha256", memberHash)
        val manifest = JSONObject().put("schema", "kivotos-workflow-package-v1")
            .put("flowId", flow).put("files", JSONArray().put(member))
        return temporary.newFile().also { file ->
            ZipOutputStream(file.outputStream()).use { zip ->
                for ((name, bytes) in listOf("kivotos-manifest.json" to manifest.toString().toByteArray(), entry to csv)) {
                    zip.putNextEntry(ZipEntry(name).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                    })
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }
    }

    @Test fun bundleAndMemberMatchTheOriginalBytes() {
        val file = fixture()
        val result = inspectWorkflowBundle(file, name, researchHash(file.readBytes()))
        assertEquals(flow, result.flowId)
        assertEquals("汇总.csv", result.members.single().name)
        assertArrayEquals(csv, readWorkflowMember(file, result.members.single()))
    }

    @Test fun wrongWholeHashMemberHashAndFlowAreRejected() {
        val file = fixture()
        assertThrows(IllegalArgumentException::class.java) { inspectWorkflowBundle(file, name, "0".repeat(64)) }
        assertThrows(IllegalArgumentException::class.java) {
            inspectWorkflowBundle(file, "workflow-00000000.zip", researchHash(file.readBytes()))
        }
        val mismatched = fixture("0".repeat(64))
        assertThrows(IllegalArgumentException::class.java) {
            inspectWorkflowBundle(mismatched, name, researchHash(mismatched.readBytes()))
        }
    }

    @Test fun filenameAndTransferNumberCanFindAnItemBeyondTheFirstTwenty() {
        val originals = (1..23).map { index ->
            TransferFile("11111111-0000-4000-8000-${index.toString().padStart(12, '0')}", "输入$index.txt", 1, "0".repeat(64), 1, "complete")
        }
        val packageRow = TransferFile("afa12345-0000-4000-8000-000000000000", name, 400, "0".repeat(64), 400, "complete")
        val all = originals + packageRow
        assertEquals(listOf(packageRow), filterTransferFiles(all, "  AFA12345 ", false))
        assertEquals(listOf(packageRow), filterTransferFiles(all, flow.take(8), true))
        assertEquals(listOf(originals.last()), filterTransferFiles(all, "输入23", false))
        assertTrue(filterTransferFiles(all, "输入", true).isEmpty())
    }
}
