package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import org.json.JSONArray

class DialoguePunctuationTest {
    private val members=listOf(GroupMember("a","阿罗娜",""),GroupMember("b","普拉娜",""))
    private val raw=JSONObject().put("messages",JSONArray().put(JSONObject().put("speakerId","a").put("text","老师，我把您发的后段.txt浏览了一遍，没看到bilibili或哔哩哔哩的字段。"))
        .put(JSONObject().put("speakerId","b").put("text","确认。此片段只到字符30976，且未出现bilibili字样或包名（如 tv.danmaku.bili），无法从数字ID可靠反推出B站规则。"))).toString()
    private val c=Conversation(id="group",name="什亭之匣",persona="",mode="dialogue",members=members,messages=listOf(ChatMessage(id="u",text="找一下有没有bilibili有关的规则",mine=true,mode="dialogue")))
    private fun pending()=JSONObject().put("scope","scope").put("anchor","u").put("phase","reply").put("mode","dialogue").put("attempted",true).put("receivedOutput",raw).put("deliveryBlocked",true)
        .put("deliveryError","回复格式校验失败：回复仍包含动作或旁白，已拦截，请重试。").put("body",JSONObject().put("id","original").put("thread","group"))
    @Test fun screenshotGroupResponseRetainsBothSpeakers(){val rows=parseGroupReply(raw,members,2,2);assertEquals(listOf("a","b"),rows.map{it.speakerId});assertTrue(rows[1].text.contains("（如 tv.danmaku.bili）"))}
    @Test fun explanatoryParenthesesMathAndMarkdownAreNotStageDirections(){for(t in listOf("包名（如 tv.danmaku.bili）","总计120元（含税）","例如 (x + 1) * 2 = 6","文件 **后段.txt** 已检查","使用 *.txt 筛选","微笑曲线（经济学术语）","原文包含字段‘动作：点击保存’")){assertEquals(t,parseDialogueReply(JSONObject().put("message",t).toString()))}}
    @Test fun actualStageDirectionsStillRefused(){for(t in listOf("（微笑）我到了","(点头) 好的","*微笑* 老师好","＊点头＊ 好","（旁白）我到了","（动作：推门）老师好","旁白：她走到门口")){assertTrue(t,runCatching{parseDialogueReply(JSONObject().put("message",t).toString())}.isFailure)}}
    @Test fun malformedPayloadAndUnknownSpeakerStillRefused(){assertTrue(runCatching{parseDialogueReply("{bad")}.isFailure);assertTrue(runCatching{parseGroupReply(raw.replace("\"b\"","\"unknown\""),members,2,2)}.isFailure)}
    @Test fun oldRawRestoreUsesFixedValidatorAndKeepsOriginalTimestamp(){val rows=hermesRawMessages(c,"raw-file","Hermes模型正文 · reply\n2026-11-03T14:35:58.908197Z\n$raw");assertEquals(2,rows.size);assertEquals(java.time.Instant.parse("2026-11-03T14:35:58.908197Z").toEpochMilli(),rows[0].time)}
    @Test fun onlyAffectedCachedReplyIsEligible(){assertTrue(mayRecoverPunctuationBlockedReply(c,pending(),"scope"));assertFalse(mayRecoverPunctuationBlockedReply(c,pending().put("deliveryError","保存失败"),"scope"));assertFalse(mayRecoverPunctuationBlockedReply(c,pending().put("punctuationRecoveryAttempted",true),"scope"))}
    @Test fun recoveryCannotCrossOwnerServerModeOrAnchor(){assertFalse(mayRecoverPunctuationBlockedReply(c,pending(),"other"));assertFalse(mayRecoverPunctuationBlockedReply(c,pending().put("anchor","old"),"scope"));assertFalse(mayRecoverPunctuationBlockedReply(c,pending().put("mode","story"),"scope"));assertFalse(mayRecoverPunctuationBlockedReply(c,pending().put("body",JSONObject().put("id","original").put("thread","other")),"scope"))}
    @Test fun alreadyDeliveredReplyCannotBeAutomaticallyInsertedAgain(){val displayed=c.copy(messages=c.messages+ChatMessage(text="回复",mine=false,replyToId="u",mode="dialogue"));assertFalse(mayRecoverPunctuationBlockedReply(displayed,pending(),"scope"))}
    @Test fun invalidCachedActionIsNotSilentlyAccepted(){assertFalse(mayRecoverPunctuationBlockedReply(c,pending().put("receivedOutput",raw.replace("确认。","（微笑）确认。")),"scope"))}
    @Test fun storyProseRemainsASeparateMode(){assertTrue(runCatching{storyReplyData("{\"story\":\"她微笑着推开门。\",\"sceneUpdate\":null}")}.isSuccess)}
}
