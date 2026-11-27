package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MobileCompanionTest {
    @Test fun requestedPhotoUsesCurrentRoleAndExtractsExplicitSubject(){
        val c=Conversation(name="早濑优香",persona="")
        assertEquals("image",mobileToolIntent("发一张你的照片吧"))
        assertNull(mobileToolIntent("不要发照片"))
        assertNull(mobileToolIntent("别发图片"))
        assertEquals("早濑优香",mobileMediaTopic(c,"发一张你的照片吧","image"))
        assertEquals("早濑优香",mobileMediaTopic(c,"（可以使用工具从网上直接找一张早濑优香的图片）","image"))
        assertEquals("猫咪",mobileMediaTopic(c,"找一张猫咪的照片","image"))
        assertEquals("早濑优香",mobileMediaTopic(c,"找早濑优香的视频","video"))
    }
    @Test fun characterImageAndItsProvenanceUseTheSameVerifiedRepository(){
        assertTrue(validInteractionImage("https://raw.githubusercontent.com/SchaleDB/SchaleDB/main/images/student/portrait/10016.webp"))
        assertTrue(validDiscoveryLink("https://github.com/SchaleDB/SchaleDB/blob/main/images/student/portrait/10016.webp"))
        assertFalse(validInteractionImage("https://raw.githubusercontent.com/other/repo/main/10016.webp"))
    }
    @Test fun explicitCreationAndSearchAreSelected(){assertEquals("python",mobileToolIntent("再画一张普拉娜吧"));assertEquals("video",mobileToolIntent("找几个猫咪视频"));assertEquals("image",mobileToolIntent("找几张星空图片"))}
    @Test fun explanationsAndNegativesDoNotExecute(){for(q in listOf("不要画图","只讲怎么生成CSV","如何找视频","可以吗"))assertNull(mobileToolIntent(q))}
    @Test fun batchIsBoundedAndSingleTaskKeepsLineBreaks(){assertEquals(listOf("画图","汇总CSV"),mobileBatchPrompts("画图\n汇总CSV",true));assertEquals(1,mobileBatchPrompts("第一点\n第二点",false).size)}
    @Test(expected=IllegalArgumentException::class) fun oversizedBatchIsRejected(){mobileBatchPrompts((1..6).joinToString("\n"){"任务$it"},true)}
    @Test fun selectedCsvIsPreservedExactly(){val rows=mobileInputRows(listOf("数据.csv" to "分类,金额\n饭,20"));assertEquals("分类,金额\n饭,20",rows.getJSONObject(0).getString("text"))}
    @Test(expected=IllegalArgumentException::class) fun duplicateInputsAreRejected(){mobileInputRows(listOf("a.csv" to "x","a.csv" to "y"))}
    @Test(expected=IllegalArgumentException::class) fun unknownInputNameIsRejected(){mobileInputRows(listOf("../key.txt" to "x"))}
    @Test(expected=IllegalArgumentException::class) fun inputContentIsBounded(){mobileInputRows(listOf("a.csv" to "x".repeat(6001)))}
    @Test fun utf8InputUsesBoundedStreamAndBomIsRemoved(){assertEquals("中文",readMobileInput("\uFEFF中文".byteInputStream()))}
    @Test(expected=IllegalArgumentException::class) fun oversizedByteStreamIsRejected(){readMobileInput(ByteArray(24001).inputStream())}
    @Test fun realDiscoveryHasSourceAndCoverage(){val v=JSONObject().put("state","ready").put("title","猫咪").put("url","https://www.bilibili.com/video/BV1xx411c7mD").put("coverage","未观看完整视频");val text=mobileDiscoveryText(v);assertTrue(text.contains("BV1xx411c7mD"));assertTrue(text.contains("未观看完整视频"))}
    @Test(expected=IllegalArgumentException::class) fun unknownDiscoveryUrlIsRejected(){mobileDiscoveryText(JSONObject().put("state","ready").put("title","a").put("url","https://evil.example/"))}
    @Test fun actualGeneratedFilesAreDistinguishedFromQueuedState(){val j=JSONObject().put("title","统计").put("state","queued").put("files",JSONArray());assertFalse(mobileJobMessage(j).contains("已生成"));j.put("state","complete").put("files",JSONArray().put(JSONObject().put("name","结果.csv").put("size",20)));assertTrue(mobileJobMessage(j).contains("结果.csv"))}
}
