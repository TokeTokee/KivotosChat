package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QqStickerReviewTest {
    private val route=JSONObject().put("id","route")
    private val state=JSONObject().put("routeId","route").put("batchId","request-review-0001")
    private val item=JSONObject().put("id","a".repeat(64)).put("state","proposed")
    @Test fun startCarriesExplicitPaidConfirmationAndStableRequestId() {
        val payload=qqStickerReviewStart(route,2,"request-review-0001")
        assertTrue(payload.getBoolean("confirmPaid"));assertEquals("request-review-0001",payload.getString("requestId"));assertEquals(2,payload.getInt("revision"))
    }
    @Test fun acceptAndRejectArePerItemWithExactBatch() {
        val yes=qqStickerReviewDecision(route,state,item,true);val no=qqStickerReviewDecision(route,state,item,false)
        assertEquals("sticker-review-accept",yes.getString("action"));assertEquals("sticker-review-reject",no.getString("action"))
        assertEquals(item.getString("id"),yes.getString("stickerId"));assertEquals(state.getString("batchId"),yes.getString("batchId"))
    }
    @Test fun anotherRouteOrNonProposedItemCannotBeConfirmed() {
        for((other,current) in listOf(JSONObject().put("routeId","other").put("batchId","batch") to item,state to JSONObject(item.toString()).put("state","accepted"))) {
            try {qqStickerReviewDecision(route,other,current,true);fail("invalid decision accepted")}catch(_:IllegalArgumentException){}
        }
    }
    @Test fun failedAndRejectedStatesCannotReadAsApplied() {
        assertTrue(qqStickerReviewLabel("rejected").contains("保留原"));assertTrue(qqStickerReviewLabel("failed").contains("未改"));assertTrue(qqStickerReviewLabel("proposed").contains("等待"))
        assertTrue(qqStickerReviewLabel("accepted").contains("已确认并应用"))
    }
    @Test fun enablingNeedsTheIndividualAcceptAction() {
        assertFalse(qqStickerReviewDecision(route,state,item,true).getBoolean("enableForUse"))
        assertTrue(qqStickerReviewDecision(route,state,item,true,true).getBoolean("enableForUse"))
        assertFalse(qqStickerReviewDecision(route,state,item,false,true).getBoolean("enableForUse"))
    }
}
