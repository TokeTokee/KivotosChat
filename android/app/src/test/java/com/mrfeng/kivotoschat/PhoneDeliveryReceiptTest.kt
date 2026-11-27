package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test

class PhoneDeliveryReceiptTest {
    @Test fun receiptExplainsWhatWasActuallySavedWithoutClaimingItWasRead(){
        val raw=phoneSavedReceipt("12345678-original","dialogue",3,1793440000000).toString()
        val label=phoneSavedReceiptLabel(raw)
        assertTrue(label.contains("手机最近保存"));assertTrue(label.contains("3段"));assertTrue(label.contains("12345678"));assertTrue(label.contains("未表示你已阅读"))
        assertFalse(raw.contains("message"));assertFalse(raw.contains("text"))
    }
    @Test fun brokenReceiptHasAnActionableReadOnlyNotice(){
        assertEquals("",phoneSavedReceiptLabel(null))
        val result=phoneSavedReceiptLabel("{secret:bad}")
        assertTrue(result.contains("原会话"));assertFalse(result.contains("secret"));assertTrue(result.contains("没有重新"))
    }
    @Test fun invalidModeAndUnboundedMetadataAreRejected(){
        for(block in listOf<()->Unit>({phoneSavedReceipt("a","bad",1,0)},{phoneSavedReceipt("a","dialogue",0,0)},{phoneSavedReceipt("a","story",21,0)},{phoneSavedReceipt("a","story",1,-1)})){
            try{block();fail()}catch(_:IllegalArgumentException){}
        }
    }
}
