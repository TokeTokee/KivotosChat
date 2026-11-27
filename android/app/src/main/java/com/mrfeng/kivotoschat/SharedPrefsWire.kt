package com.mrfeng.kivotoschat

import android.content.Context
import org.json.JSONObject

internal val sharedPreferenceNames=setOf("displayName","social","linked","modeHints","theme","intensity","online","background","stage","onlinePolicy","offlinePolicy")

private fun policy(min:Int,max:Int,start:Int,end:Int,limit:Int,mode:String,parts:Int,events:Int,chance:Int,life:Boolean,media:Boolean,python:Boolean,startMinute:Int,endMinute:Int,focus:String)=
    JSONObject().put("min",min).put("max",max).put("start",start).put("end",end).put("limit",limit)
        .put("startMinute",startMinute).put("endMinute",endMinute).put("focus",focus)
        .put("lane",if(mode=="auto")"ai" else mode).put("extraParts",parts).put("eventLimit",events)
        .put("eventChance",chance).put("lifeEvents",life).put("lifeMedia",media).put("lifePython",python)

internal fun sharedPreferenceRows(c:Context,p:AppPreferences,online:OnlineOutreachStore,offline:OutreachStore,rooms:List<Conversation>):Map<String,String>{
    val store=c.getSharedPreferences("app-preferences-v1",0)
    return buildMap{
        fun add(id:String,v:Any){put("pref/base/"+id,JSONObject().put("id",id).put("v",v).toString())}
        c.getSharedPreferences("moment-rules-v1",0).getString("rules",null)?.let{raw->with(momentRulesFromJson(raw)){
            add("social",JSONObject().put("roleMin",roleMin).put("roleMax",roleMax).put("userMin",userMin).put("userMax",userMax)
                .put("welcomeMin",welcomeMin).put("welcomeMax",welcomeMax).put("window",welcomeMinutes).put("chance",randomChance))}}
        val on=c.getSharedPreferences("online-outreach-v1",0)
        val off=c.getSharedPreferences("outreach-v1",0)
        val display=readUserProfile(c).visibleId
        if(display!="我" || c.getSharedPreferences("user-profile-v1",0).getBoolean("displayEdited",false))add("displayName",display)
        val momentFlags=c.getSharedPreferences("moment-automatic-v1",0)
        for(room in rooms){
            val id=room.id
            if(momentFlags.contains(id)||room.contactCard.autoMoments)put("pref/$id/actorPosts",JSONObject().put("id","actorPosts").put("v",momentFlags.getBoolean(id,room.contactCard.autoMoments)).toString())
            if(!room.memoryLearning.enabled || !room.memoryLearning.autoSave || !room.autoCompact || !room.compactMemory || "pref/$id/actorMemory" in DeviceContinuity.shared)
                put("pref/$id/actorMemory",JSONObject().put("id","actorMemory").put("learning",room.memoryLearning.enabled)
                    .put("autoSave",room.memoryLearning.autoSave).put("compactContext",room.autoCompact).put("compactMemory",room.compactMemory).toString())
            if(on.contains("$id.defaults")||on.contains("$id.quickEnabled")||on.contains("$id.enabled")||offline.hasCustomSettings(id))with(online.settings(id)){
                val custom=if(online.followsDefault(id))JSONObject.NULL else policy(minMinutes,maxMinutes,startHour,endHour,dailyLimit,targetMode,extraParts,eventLimit,eventChance,lifeEvents,lifeMedia,lifePython,startMinute,endMinute,focus)
                put("pref/$id/actorOnline",JSONObject().put("id","actorOnline").put("enabled",enabled).put("custom",custom).toString())
            }
            if(off.contains("$id.defaults")||off.contains("$id.enabled"))with(offline.settings(id)){
                val custom=if(offline.followsDefault(id))JSONObject.NULL else policy(minMinutes,maxMinutes,startHour,endHour,dailyLimit,targetMode,extraParts,eventLimit,eventChance,lifeEvents,lifeMedia,lifePython,startMinute,endMinute,focus).put("maxUnanswered",maxUnanswered)
                put("pref/$id/actorOffline",JSONObject().put("id","actorOffline").put("custom",custom).toString())
            }
        }
        val continuity=messageActionPrefs(c)
        if(continuity.contains("linkedStoryHistory"))add("linked",continuity.getBoolean("linkedStoryHistory",true))
        if(continuity.contains("modeSuggestions"))add("modeHints",continuity.getBoolean("modeSuggestions",true))
        if(store.contains("usage_intensity"))add("intensity",p.intensity)
        if(store.contains("theme_mode"))add("theme",when(p.themeMode){AppThemeMode.FOLLOW_SYSTEM->"system";else->p.themeMode.storageValue})
        if(store.contains("online_proactive_enabled"))add("online",p.onlineProactiveEnabled)
        if(store.contains("background_online_proactive"))add("background",p.backgroundOnlineProactiveEnabled)
        if(store.contains("stage_length"))with(p.stageReading){add("stage",JSONObject().put("length",length).put("speed",speed).put("size",size)
            .put("prefetch",prefetch).put("minLines",minLines).put("maxLines",maxLines).put("flash",flash).put("reveal",reveal)
            .also{if(narrative!="natural")it.put("narrative",narrative)})}
        if(c.getSharedPreferences("online-outreach-v1",0).contains("defaults.enabled"))with(online.defaults()){
            add("onlinePolicy",policy(minMinutes,maxMinutes,startHour,endHour,dailyLimit,targetMode,extraParts,eventLimit,eventChance,lifeEvents,lifeMedia,lifePython,startMinute,endMinute,focus))}
        if(c.getSharedPreferences("outreach-v1",0).contains("defaults.enabled"))with(offline.globalDefaults()){
            add("offlinePolicy",policy(minMinutes,maxMinutes,startHour,endHour,dailyLimit,targetMode,extraParts,eventLimit,eventChance,lifeEvents,lifeMedia,lifePython,startMinute,endMinute,focus).put("maxUnanswered",maxUnanswered))}
    }
}
internal fun readSharedStage(v:JSONObject)=StageReading(length=v.getInt("length"),speed=v.getInt("speed"),size=v.getInt("size"),
    prefetch=v.getInt("prefetch"),minLines=v.getInt("minLines"),maxLines=v.getInt("maxLines"),flash=v.getBoolean("flash"),reveal=v.getInt("reveal"),narrative=v.optString("narrative","natural"))

internal fun OnlineOutreachSettings.withSharedPolicy(v:JSONObject)=copy(
    minMinutes=v.getInt("min"),maxMinutes=v.getInt("max"),startHour=v.getInt("start"),endHour=v.getInt("end"),startMinute=v.optInt("startMinute",startMinute),endMinute=v.optInt("endMinute",endMinute),focus=v.optString("focus",focus),
                            dailyLimit=v.getInt("limit"),targetMode=v.getString("lane").let{if(it=="ai")"auto" else it},extraParts=v.optInt("extraParts",extraParts),eventLimit=v.optInt("eventLimit",eventLimit),
                            eventChance=v.optInt("eventChance",eventChance),lifeEvents=v.optBoolean("lifeEvents",lifeEvents),lifeMedia=v.optBoolean("lifeMedia",lifeMedia),lifePython=v.optBoolean("lifePython",lifePython))

internal fun OutreachSettings.withSharedPolicy(v:JSONObject)=copy(
    minMinutes=v.getInt("min"),maxMinutes=v.getInt("max"),startHour=v.getInt("start"),endHour=v.getInt("end"),startMinute=v.optInt("startMinute",startMinute),endMinute=v.optInt("endMinute",endMinute),focus=v.optString("focus",focus),
                            dailyLimit=v.getInt("limit"),targetMode=v.getString("lane").let{if(it=="ai")"auto" else it},maxUnanswered=v.optInt("maxUnanswered",maxUnanswered),extraParts=v.optInt("extraParts",extraParts),
                            eventLimit=v.optInt("eventLimit",eventLimit),eventChance=v.optInt("eventChance",eventChance),lifeEvents=v.optBoolean("lifeEvents",lifeEvents),lifeMedia=v.optBoolean("lifeMedia",lifeMedia),lifePython=v.optBoolean("lifePython",lifePython))
