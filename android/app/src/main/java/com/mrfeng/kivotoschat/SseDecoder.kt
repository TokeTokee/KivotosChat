package com.mrfeng.kivotoschat

/** Decodes SSE framing independently of JSON, including comments and multiline data. */
internal class SseDecoder(private val maxEventChars: Int = 262144) {
    private val data = StringBuilder()
    private var hasData = false
    private var firstLine = true
    fun accept(raw: String): String? {
        val line = if (firstLine) raw.removePrefix("\uFEFF") else raw
        firstLine = false
        if (line.isEmpty()) return finish()
        if (line.startsWith(":")) return null
        val field = line.substringBefore(':')
        if (field != "data") return null
        val value = if (line.contains(':')) line.substringAfter(':').removePrefix(" ") else ""
        require(data.length + value.length + 1 <= maxEventChars) { "流式事件过大。" }
        if (hasData) data.append('\n')
        data.append(value); hasData = true
        return null
    }
    fun finish(): String? {
        if (!hasData) return null
        val event = data.toString()
        data.setLength(0); hasData = false
        return event
    }
}
