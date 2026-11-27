package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class SseDecoderTest {
    @Test fun commentsAndMetadataAreIgnored() {
        val d = SseDecoder()
        assertNull(d.accept(": ping"))
        assertNull(d.accept("event: message"))
        assertNull(d.accept("id: 1"))
        assertNull(d.accept(""))
    }
    @Test fun chunksDispatchOnlyAtEventBoundary() {
        val d = SseDecoder()
        assertNull(d.accept("data: {\"text\":\"你好\"}"))
        assertEquals("{\"text\":\"你好\"}", d.accept(""))
        assertNull(d.accept(""))
    }
    @Test fun multilineDataAndEmptyDataArePreserved() {
        val d = SseDecoder()
        d.accept("data: first")
        d.accept("data")
        d.accept("data:  indented")
        assertEquals("first\n\n indented", d.accept(""))
    }
    @Test fun eofFlushesFinalEventOnce() {
        val d = SseDecoder()
        d.accept("data: [DONE]")
        assertEquals("[DONE]", d.finish())
        assertNull(d.finish())
    }
    @Test fun utf8BomIsRemovedOnlyAtStart() {
        val d = SseDecoder()
        d.accept("\uFEFFdata: 老师")
        assertEquals("老师", d.accept(""))
        d.accept("data: \uFEFFtext")
        assertEquals("\uFEFFtext", d.accept(""))
    }
    @Test fun oversizedEventsFailBeforeUnboundedGrowth() {
        val d = SseDecoder(8)
        d.accept("data: 1234")
        try { d.accept("data: 5678"); fail("Expected size limit") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun eventBufferResetsAfterDispatch() {
        val d = SseDecoder(8)
        repeat(1000) {
            d.accept("data: 1234567")
            assertEquals("1234567", d.accept(""))
        }
    }
}
