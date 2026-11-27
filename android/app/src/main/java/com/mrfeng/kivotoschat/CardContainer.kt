package com.mrfeng.kivotoschat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream

internal const val MAX_CARD_FILE_BYTES = 16 * 1024 * 1024
internal const val MAX_CARD_JSON_BYTES = 1024 * 1024
private val PNG_SIGNATURE = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)

internal fun readBounded(input: InputStream, limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size().toLong() + count <= limit) { "文件或角色卡内容超过大小限制。" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun utf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")

internal fun cardJsonFromFile(bytes: ByteArray): String {
    require(bytes.size <= MAX_CARD_FILE_BYTES) { "角色卡文件不能超过 16 MB。" }
    if (bytes.size < 8 || !bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) {
        require(bytes.size <= MAX_CARD_JSON_BYTES) { "JSON 角色卡不能超过 1 MB。" }
        return utf8(bytes)
    }
    fun uint(at: Int): Long = ByteBuffer.wrap(bytes, at, 4).int.toLong() and 0xffffffffL
    var position = 8
    var ended = false
    val cards = mutableMapOf<String, String>()
    while (position + 12 <= bytes.size) {
        val lengthLong = uint(position)
        require(lengthLong <= bytes.size.toLong() - position - 12) { "PNG 数据被截断。" }
        val length = lengthLong.toInt()
        val type = String(bytes, position + 4, 4, Charsets.ISO_8859_1)
        val crc = CRC32().apply { update(bytes, position + 4, length + 4) }
        require(crc.value == uint(position + 8 + length)) { "PNG 校验失败，文件可能损坏。" }
        if (type in setOf("tEXt", "zTXt", "iTXt")) {
            val body = bytes.copyOfRange(position + 8, position + 8 + length)
            val separator = body.indexOf(0)
            if (separator in 1..79) {
                val keyword = String(body, 0, separator, Charsets.ISO_8859_1)
                if (keyword == "chara" || keyword == "ccv3") {
                    require(!cards.containsKey(keyword)) { "PNG 含有重复的角色卡数据，无法确定应导入哪一份。" }
                    var offset = separator + 1
                    var compressed = false
                    if (type == "zTXt") {
                        require(offset < body.size && body[offset].toInt() == 0) { "不支持的 PNG 文本压缩方式。" }
                        compressed = true; offset++
                    } else if (type == "iTXt") {
                        require(offset + 2 <= body.size && body[offset].toInt() in 0..1 && body[offset + 1].toInt() == 0) { "PNG 文本块格式无效。" }
                        compressed = body[offset].toInt() == 1; offset += 2
                        repeat(2) {
                            while (offset < body.size && body[offset].toInt() != 0) offset++
                            require(offset < body.size) { "PNG 文本块被截断。" }
                            offset++
                        }
                    }
                    val encoded = body.copyOfRange(offset, body.size)
                    val textBytes = if (compressed) InflaterInputStream(ByteArrayInputStream(encoded)).use { readBounded(it, 1500000) } else encoded
                    require(textBytes.size <= 1500000) { "角色卡元数据过大。" }
                    val base64 = String(textBytes, Charsets.ISO_8859_1).filterNot { it.isWhitespace() }
                    val decoded = Base64.getDecoder().decode(base64)
                    require(decoded.size <= MAX_CARD_JSON_BYTES) { "角色卡 JSON 不能超过 1 MB。" }
                    cards[keyword] = utf8(decoded)
                }
            }
        }
        position += length + 12
        if (type == "IEND") { require(length == 0); ended = true; break }
    }
    require(ended) { "PNG 文件不完整。" }
    return cards["ccv3"] ?: cards["chara"] ?: throw IllegalArgumentException("这是一张普通 PNG 图片，没有嵌入角色卡。")
}

internal fun checkJsonDepth(text: String) {
    var depth = 0
    var inString = false
    var escaped = false
    for (c in text) {
        if (inString) {
            if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
        } else when (c) {
            '"' -> inString = true
            '{', '[' -> { depth++; require(depth <= 64) { "角色卡 JSON 嵌套过深。" } }
            '}', ']' -> depth--
        }
    }
}
