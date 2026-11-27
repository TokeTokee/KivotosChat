package com.mrfeng.kivotoschat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class MentionPickerTest {
    private fun value(text:String,caret:Int=text.length)=TextFieldValue(text,TextRange(caret))
    private val members=listOf(GroupMember("a","阿罗娜",""),GroupMember("b","普拉娜",""))
    @Test fun singleAtAndPartialNameFilterIncrementally() {
        assertEquals("",activeMention(value("@"))!!.query)
        assertEquals(listOf("a"),filterMentionMembers(members,activeMention(value("你好 @阿"))!!.query).map{it.id})
        assertEquals(2,filterMentionMembers(members,"娜").size)
    }
    @Test fun unmatchedMentionStaysLiteralAndCanMatchAgainAfterDeletion() {
        val input=value("@不存在")
        assertTrue(filterMentionMembers(members,activeMention(input)!!.query).isEmpty())
        assertEquals("@不存在",input.text)
        assertEquals(2,filterMentionMembers(members,activeMention(value("@"))!!.query).size)
    }
    @Test fun addressesCompletedTokensAndSelectionsDoNotOpenSuggestions() {
        listOf("a@b.com","foo@@","@阿罗娜 ","@阿，","普通文本").forEach{assertNull(it,activeMention(value(it)))}
        assertNull(activeMention(TextFieldValue("@阿",TextRange(0,2))))
    }
    @Test fun selectionReplacesOnlyCurrentTokenAndPreservesSuffix() {
        val input=value("前文 @阿 后文",5)
        val result=insertMention(input,members.first(),activeMention(input))
        assertEquals("前文 @阿罗娜  后文",result.text)
        assertEquals(8,result.selection.start)
    }
    @Test fun buttonInsertsAtCaretRatherThanAppendingToDraft() {
        val result=insertMention(value("前文 后文",3),members.last(),null)
        assertEquals("前文 @普拉娜 后文",result.text)
        assertEquals(result.text.indexOf("后文"),result.selection.start)
    }
}
