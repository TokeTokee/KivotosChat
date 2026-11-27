package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class ChatLinkTest {
    @Test fun acceptsConversationLink() {
        assertEquals("role-123", conversationFromLink("kivotoschat://chat/role-123"))
    }
    @Test fun rejectsOtherActionsAndMalformedLinks() {
        listOf(null, "", "https://chat/role", "kivotoschat://other/role", "kivotoschat://chat/",
            "kivotoschat://chat/a/b", "kivotoschat://chat/a?token=secret", "kivotoschat://chat/a#b",
            "kivotoschat://user@chat/a", "kivotoschat://chat:80/a", "kivotoschat://chat/%2Fa")
            .forEach { assertNull(conversationFromLink(it)) }
    }
}
