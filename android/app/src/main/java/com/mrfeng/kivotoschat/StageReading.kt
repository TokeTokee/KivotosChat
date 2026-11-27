package com.mrfeng.kivotoschat

import kotlin.math.roundToLong

internal data class StageReading(val length:Int=1,val speed:Int=1,val size:Int=1,val prefetch:Int=10,val minLines:Int=stageLengths[length].first,val maxLines:Int=stageLengths[length].last,val flash:Boolean=false,val reveal:Int=1,val narrative:String="natural")
internal data class NarrativePreset(val id:String,val label:String,val guide:String)
internal val narrativePresets=listOf(
    NarrativePreset("natural","跟随剧情",""),
    NarrativePreset("everyday","日常相处","把注意力放在现场的小事、角色间不同的习惯和自然停顿。让一处细节带来新的互动。"),
    NarrativePreset("mystery","线索探查","通过角色可观察到的细节推进调查。区分推测和亲眼所见；让老师决定要追问的线索，保留尚未揭晓的答案。"),
    NarrativePreset("improv","角色即兴","让一个在场角色主动做一件与自己有关的事。另一人可以接招、拆台或误会；用行动的后果引出下一拍。"),
    NarrativePreset("intimate","细腻相处","从两人记得的小事起笔。让迟疑、追问或一句意料之外的实话改变彼此的态度，给老师留一次真正能表态的机会。"),
    NarrativePreset("ensemble","群像互动","让在场角色带着各自的目标彼此回应。可以旁听或持不同意见，延续已经作出的决定。"))
internal fun narrativePreset(id:String)=narrativePresets.find { it.id==id } ?: narrativePresets.first()
internal val stageLengths=listOf(6..10,30..40,45..55)
internal fun stageReadingDelay(chars:Int,speed:Int):Long {
    val regular=(1200L+85L*chars).coerceIn(2200L,9500L)
    return (regular*listOf(1.45,1.0,.67)[speed]).roundToLong()
}

internal class StageScriptFormatError(val detail:String="模型返回的剧本 JSON 不完整或无法解析。"):IllegalArgumentException(detail)

// Keep the provider's output allowance on the retry. Only the screenplay target shrinks.
internal class StageBatchSizing(initial:IntRange){
    private var target=initial

    suspend fun <T> request(checkCurrent:()->Unit,generate:suspend (IntRange)->T):T {
        var formatRetry:IntRange?=null
        repeat(2){attempt->
            val requested=formatRetry ?: target
            try {
                return generate(requested)
            } catch(invalid:StageScriptFormatError){
                checkCurrent()
                if(attempt==1)throw IllegalArgumentException("模型返回的剧本仍无法解析：${invalid.detail}",invalid)
                formatRetry=maxOf(3,requested.first/2)..maxOf(3,requested.last/2)
            } catch(limit:OutputLengthLimit){
                checkCurrent()
                if(requested.last==3)throw IllegalArgumentException("模型连 3 句完整剧本也未能输出。请检查接口输出上限，或更换演出模型。",limit)
                val smaller=maxOf(3,requested.first/2)..maxOf(3,requested.last/2)
                if(smaller.last<target.last)target=smaller
                if(attempt==1)throw IllegalArgumentException("本批缩短至 ${requested.first}～${requested.last} 句后仍达到输出上限。可手动重试更短的一批，或检查模型的输出上限。",limit)
            }
        }
        error("未取得剧本")
    }
}
