package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
class DesktopViewTest {
    @Test fun viewerOnlyBuildsReadOnlyActions() {
        assertEquals("frame",screenViewRequest("frame").getString("action"))
        assertEquals(1,screenViewRequest("status").length())
        for(action in listOf("click","type","system.run","http://example.invalid","")) {
            try {screenViewRequest(action);fail("Unsafe viewer action accepted")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun screenBoundsRejectLargeAndEmptyImages() {
        validateScreenDimensions(960,540);validateScreenDimensions(1,1)
        for(pair in listOf(0 to 1,1 to 0,961 to 1,1 to 961,-1 to 20,50000 to 50000)) {
            try {validateScreenDimensions(pair.first,pair.second);fail("Invalid image accepted")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun framesCannotUseModelTextOrAnotherActionAsPluginEnvelope() {
        val raw=JSONObject().put("schema","kivotos-screen-view-v1").put("source","pc-plugin").put("action","frame")
        screenViewEnvelope(raw,"frame")
        for(value in listOf(JSONObject(raw.toString()).put("source","model"),JSONObject(raw.toString()).put("schema","other"),JSONObject(raw.toString()).put("action","status"))) {
            try {screenViewEnvelope(value,"frame");fail("Invalid provenance accepted")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun aDocumentViewerCannotDriftToADifferentComputerOrBlankBinding() {
        val config=ApiConfig("https://example.com/assistant","token","openclaw/main",false)
        requireDesktopViewingEndpoint(config,null)
        requireDesktopViewingEndpoint(config,"https://example.com/assistant/v1")
        for(endpoint in listOf("","https://different.example/assistant/v1")) {
            try{requireDesktopViewingEndpoint(config,endpoint);fail("Wrong computer accepted")}catch(_:IllegalArgumentException){}
        }
    }
}
