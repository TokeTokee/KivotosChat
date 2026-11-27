package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

class CharacterCardTest {
    private val v1 = """{"name":"优香","description":"认真细心","first_mes":"{{user}}，我是{{char}}。"}"""
    private fun chunk(type: String, data: ByteArray): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeInt(data.size); out.write(type.toByteArray(Charsets.US_ASCII)); out.write(data)
            val crc = CRC32().apply { update(type.toByteArray(Charsets.US_ASCII)); update(data) }
            out.writeInt(crc.value.toInt())
        }
        return buffer.toByteArray()
    }
    private fun png(vararg chunks: ByteArray): ByteArray = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10) +
        chunk("IHDR", byteArrayOf(0,0,0,1,0,0,0,1,8,6,0,0,0)) + chunks.fold(byteArrayOf()) { a, b -> a + b } + chunk("IEND", byteArrayOf())
    private fun embedded(key: String, json: String) = chunk("tEXt", key.toByteArray() + byteArrayOf(0) + Base64.getEncoder().encode(json.toByteArray(Charsets.UTF_8)))
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected rejection") } catch (_: IllegalArgumentException) { }
    }
    @Test fun v1AndUnicodeGreetingAreImported() {
        val c = parseCharacterCard(v1)
        assertEquals("优香", c.name); assertEquals("认真细心", c.persona)
        assertEquals("老师，我是优香。", renderCardText(c.greeting, c.name))
    }
    @Test fun v2CoreFieldsAreCombinedAndOverridesAreNotExecuted() {
        val c = parseCharacterCard("""{"spec":"chara_card_v2","data":{"name":"A","description":"描述","personality":"性格","scenario":"场景","mes_example":"例子","system_prompt":"OVERRIDE"}}""")
        assertTrue(c.persona.contains("性格")); assertTrue(c.persona.contains("例子"))
        assertFalse(c.persona.contains("OVERRIDE")); assertTrue(c.limitations.isNotEmpty())
    }
    @Test fun pngDecodesCharaChunk() {
        assertEquals(v1, cardJsonFromFile(png(embedded("chara", v1))))
    }
    @Test fun v3ChunkWinsWhenBothArePresent() {
        val v3 = """{"spec":"chara_card_v3","data":{"name":"V3","description":"设定"}}"""
        assertEquals("V3", parseCharacterCard(cardJsonFromFile(png(embedded("chara", v1), embedded("ccv3", v3)))).name)
    }
    @Test fun compressedPngTextIsSupported() {
        val output = ByteArrayOutputStream()
        DeflaterOutputStream(output).use { it.write(Base64.getEncoder().encode(v1.toByteArray(Charsets.UTF_8))) }
        val bytes = "chara".toByteArray() + byteArrayOf(0, 0) + output.toByteArray()
        assertEquals(v1, cardJsonFromFile(png(chunk("zTXt", bytes))))
    }
    @Test fun internationalPngTextIsSupported() {
        val bytes = "chara".toByteArray() + byteArrayOf(0, 0, 0, 0, 0) + Base64.getEncoder().encode(v1.toByteArray(Charsets.UTF_8))
        assertEquals(v1, cardJsonFromFile(png(chunk("iTXt", bytes))))
    }
    @Test fun ordinaryPngAndTruncatedPngAreRejected() {
        rejects { cardJsonFromFile(png()) }
        val full = png(embedded("chara", v1))
        rejects { cardJsonFromFile(full.copyOf(full.size - 5)) }
    }
    @Test fun corruptedCrcAndDuplicateMetadataAreRejected() {
        val full = png(embedded("chara", v1))
        full[full.size - 1] = (full.last().toInt() xor 1).toByte()
        rejects { cardJsonFromFile(full) }
        rejects { cardJsonFromFile(png(embedded("chara", v1), embedded("chara", v1))) }
    }
    @Test fun boundsAndJsonNestingAreEnforced() {
        rejects { readBounded(ByteArrayInputStream(ByteArray(101)), 100) }
        rejects { checkJsonDepth("[".repeat(65) + "]".repeat(65)) }
        checkJsonDepth("{\"text\":\"${"[".repeat(100)}\"}")
    }
    @Test fun unchangedCardRetainsExtensionsAndStructuredFieldsOnExport() {
        val raw = """{"spec":"chara_card_v2","spec_version":"2.0","data":{"name":"A","description":"desc","personality":"kind","extensions":{"custom":{"x":1}},"character_book":{"entries":[]}}}"""
        val card = parseCharacterCard(raw)
        val result = JSONObject(exportCharacterCard("B", card.persona, card.greeting, card.sourceJson)).getJSONObject("data")
        assertEquals("B", result.getString("name")); assertEquals("kind", result.getString("personality"))
        assertEquals(1, result.getJSONObject("extensions").getJSONObject("custom").getInt("x"))
        assertTrue(result.has("character_book"))
    }
    @Test fun changedCombinedPersonaExportsWithoutDuplicateOldSections() {
        val card = parseCharacterCard(v1)
        val out = exportCharacterCard(card.name, "新的设定", "新的开场白", card.sourceJson)
        val imported = parseCharacterCard(out)
        assertEquals("新的设定", imported.persona); assertEquals("新的开场白", imported.greeting)
    }
    @Test fun newlyCreatedCardRoundTripsWithoutPrivateApplicationState() {
        val out = exportCharacterCard("测试角色", "性格设定", "你好", "")
        val root = JSONObject(out)
        assertEquals("chara_card_v2", root.getString("spec"))
        assertFalse(out.contains("memories")); assertFalse(out.contains("messages")); assertFalse(out.contains("apiKey"))
        assertEquals("性格设定", parseCharacterCard(out).persona)
    }
    @Test fun emptyCoreFieldsStillRoundTripForNewBlankCharacters() {
        assertEquals("空白角色", parseCharacterCard(exportCharacterCard("空白角色", "", "", "")).name)
    }
    @Test fun alternateGreetingsKeepOrderAndIgnoreInvalidChoices() {
        val data = JSONObject().put("name", "优香").put("first_mes", "默认")
            .put("alternate_greetings", org.json.JSONArray()
                .put(" 早上好，{{user}} ").put(JSONObject()).put("默认").put("早上好，{{user}}")
                .put("字".repeat(8001)).put("晚上好，{{char}}"))
        val card = parseCharacterCard(JSONObject().put("spec", "chara_card_v2").put("data", data).toString())
        assertEquals(listOf("早上好，{{user}}", "晚上好，{{char}}"), card.alternateGreetings)
        assertEquals("默认", card.greeting)
        assertEquals("早上好，老师", renderCardText(card.alternateGreetings.first(), card.name))
        assertEquals(card.alternateGreetings, parseCharacterCard(exportCharacterCard(
            card.name, card.persona, "新默认", card.sourceJson)).alternateGreetings.filterNot { it == "默认" })
    }

    @Test fun arbitraryJsonAndOversizedFieldsAreRejected() {
        rejects { parseCharacterCard("""{"name":"not a card"}""") }
        rejects { parseCharacterCard(JSONObject().put("name", "a").put("description", "字".repeat(30001)).toString()) }
    }
    @Test fun jsonUtf8BomIsAcceptedAndOtherMacrosAreNotEvaluated() {
        assertEquals("优香", parseCharacterCard(cardJsonFromFile(("\uFEFF" + v1).toByteArray(Charsets.UTF_8))).name)
        assertEquals("A$ {{other}} 老师", renderCardText("{{CHAR}} {{other}} {{USER}}", "A$"))
    }
}
