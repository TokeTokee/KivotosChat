package com.mrfeng.kivotoschat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/** Only deletion touches tokens; typing and IME composition stay normal. */
internal fun editMentions(before:TextFieldValue,after:TextFieldValue,names:List<String>):TextFieldValue {
    if(after.text.length>=before.text.length||after.composition!=null)return after
    var start=0
    while(start<after.text.length&&before.text[start]==after.text[start])start++
    var end=before.text.length;var afterEnd=after.text.length
    while(end>start&&afterEnd>start&&before.text[end-1]==after.text[afterEnd-1]){end--;afterEnd--}
    // Identical prefixes such as "@甲 @乙" need the actual selection/caret.
    val removed=before.text.length-after.text.length
    val caret=after.selection.start
    if(after.selection.collapsed&&caret+removed<=before.text.length&&before.text.removeRange(caret,caret+removed)==after.text){start=caret;end=caret+removed;afterEnd=caret}
    val tokens=names.distinct().sortedByDescending{it.length}.flatMap{name->
        Regex("@"+Regex.escape(name)+"(?=\\s|$)").findAll(before.text).map{it.range.first to it.range.last+1}.toList()
    }.filter{(a,b)->start<b&&end>a}
    if(tokens.isEmpty())return after
    val left=minOf(start,tokens.minOf{it.first});val right=maxOf(end,tokens.maxOf{it.second})
    val text=before.text.substring(0,left)+after.text.substring(start,afterEnd)+before.text.substring(right)
    return TextFieldValue(text,TextRange(left+(afterEnd-start)))
}
