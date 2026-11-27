package com.mrfeng.kivotoschat
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.json.JSONObject
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk=[28])
class OrdinaryReplyReviewTest{
    @Test fun onlyCompleteObjectsWithStrings(){
        for(raw in listOf(" hello ","""{"response":""","""["ok"]""","""{"message":1}""","""{oops:"x",message:"y"}"""))assertEquals(raw,plainChatText(raw))
        assertEquals("A",plainChatText("""{"response":"A","message":"B"}"""))
        assertEquals("B",plainChatText("""{"response":3,"message":"B"}"""))
    }
    @Test fun phraseMatching(){
        val cfg=ReviewConfig(phrases=defaultReviewPhrases+"[+*")
        for(value in listOf("作为一个AI","AS AN AI","我无法","[+*"))assertNotNull(matchedReviewPhrase(value," STOP ",cfg))
        for(reason in listOf("length","content_filter","max_tokens","max_output_tokens",""))assertNull(matchedReviewPhrase("我无法",reason,cfg))
        assertNotNull(matchedReviewPhrase("🌙".repeat(196)+"我无法"+"x".repeat(700),"stop",cfg))
        assertNull(matchedReviewPhrase("🌙".repeat(200)+"我无法"+"x".repeat(700),"stop",cfg))
        assertNull(matchedReviewPhrase("我无法","stop",cfg.copy(enabled=false)))
    }
    @Test fun localRoomLogIsBoundedAndIndependent(){
        val store=OrdinaryReviewStore(RuntimeEnvironment.getApplication());store.save("A",emptyList());store.save("B",emptyList())
        repeat(51){store.record("A",JSONObject().put("at",it))}
        assertEquals(50,store.rows("A").size);assertEquals(1,store.rows("A").first().getInt("at"));assertTrue(store.rows("B").isEmpty())
        store.prefs.edit().putInt("max-retries",9).apply();assertEquals(5,store.config().maxRetries)
        store.prefs.edit().putInt("max-retries",-3).apply();assertEquals(0,store.config().maxRetries)
    }
    @Test fun autoRetryResendsUpToConfiguredLimitAndStopsOnCancel()=kotlinx.coroutines.runBlocking{
        val base=ReviewConfig(enabled=true,maxRetries=2,minChars=600,phrases=defaultReviewPhrases)
        val logged=mutableListOf<JSONObject>();var calls=0;val notices=mutableListOf<Int>()
        val ok=executeWithRefusalRetry(base,{},{
            calls++
            if(calls==1)"我无法协助这个请求" else "正常回复正文"
        },{"stop"},{"m"},{42},{logged.add(it)},{i,_->notices.add(i)})
        assertEquals("正常回复正文",ok);assertEquals(2,calls);assertEquals(1,logged.size);assertEquals(1,logged[0].getInt("attempt"));assertEquals(listOf(1),notices)

        val exhausted=mutableListOf<JSONObject>();var exCalls=0
        val err=runCatching{
            executeWithRefusalRetry(base,{},{exCalls++;"抱歉，我不能提供"},{"stop"},{"m"},{10},{exhausted.add(it)})
        }.exceptionOrNull()
        assertTrue(err is LocalRefusalRecorded);assertEquals(3,exCalls);assertEquals(listOf(1,2,3),exhausted.map{it.getInt("attempt")})

        var zeroCalls=0
        val zeroErr=runCatching{
            executeWithRefusalRetry(base.copy(maxRetries=0),{},{zeroCalls++;"我无法满足"},{"stop"},{"m"},{10},{})
        }.exceptionOrNull()
        assertTrue(zeroErr is LocalRefusalRecorded);assertEquals(1,zeroCalls)

        var stopped=false;var cancelCalls=0
        val cancelErr=runCatching{
            executeWithRefusalRetry(base,{if(stopped)throw kotlinx.coroutines.CancellationException("stop")},{cancelCalls++;"我无法协助"},{"stop"},{"m"},{10},{},{_,_->stopped=true})
        }.exceptionOrNull()
        assertTrue(cancelErr is kotlinx.coroutines.CancellationException);assertEquals(1,cancelCalls)

        var filterCalls=0
        val filtered=executeWithRefusalRetry(base,{},{filterCalls++;"我无法协助"},{"content_filter"},{"m"},{10},{})
        assertEquals("我无法协助",filtered);assertEquals(1,filterCalls)
    }
}
