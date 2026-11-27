package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeliveryRegressionTest {
    @Test fun routeAndPreferenceChanges(){
        assertEquals("server",latestDeviceRoute(listOf(DeviceSyncReport(route="wifi"),DeviceSyncReport(route="server"))))
        val before=DeviceSyncSettings(tier=2,desktop="192.168.1.3")
        assertFalse(resetWifiContact(before,before.copy(autoFiles=true)))
        assertTrue(resetWifiContact(before,before.copy(desktop="192.168.1.4")))
    }
    @Test fun heldReviewDoesNotDispatch(){assertTrue(dispatchableBatch(listOf(JSONObject().put("role","one").put("id","a").put("review",JSONObject())), emptySet()).isEmpty())}
    @Test fun conversionVsAuthoring(){assertTrue(plainFileConversion("请转成 Word"));assertFalse(plainFileConversion("请把姓名按班级整理成 Word"))}
    @Test fun malformedTransferIsSkipped(){val rows=transferMessages(mapOf("transfer/base/a" to "{","transfer/base/b" to "{}","transfer/base/c" to """{"id":"c","at":1,"text":"你好"}"""));assertEquals(setOf("transfer/base/c"),rows.keys)}
    @Test fun corruptRecipeDoesNotHideItsNeighbor(){val valid=deliveryRecipeJson(DeliveryRecipe(name="正文",formats=setOf("word")));assertEquals(listOf("正文"),validDeliveryRecipes("[null,"+valid+"]").map{it.name})}
}
