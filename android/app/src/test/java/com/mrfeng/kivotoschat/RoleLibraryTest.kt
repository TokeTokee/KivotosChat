package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class RoleLibraryTest {
    private val prefs=RolePreferences(address="小风",relationship="熟悉的搭档",style="轻松自然",examples="只示范语气",replyLength="short",memoryScope="current")
    private fun template(id:String="t",title:String="轻松模板")=RoleTemplate(id,title,"普拉娜","{{char}}称呼{{user}}。","你好，{{user}}",prefs,1)
    private fun example(id:String="e",title:String="短句",text:String="今天想聊点什么？")=RoleExample(id,title,text,1)
    private fun role()=Conversation(name="阿罗娜",persona="原设定",greeting="原开场白",messages=listOf(ChatMessage(text="真实旧聊天",mine=true)),
        memories=listOf(MemoryEntry(topic="旧记忆",text="原文",origin="manual")),contextSummary="原摘要",fileAssistantEnabled=true,quickTaskRecognition=true,
        rolePreferences=RolePreferences(address="老师",style="原风格",examples="旧示例"))
    private fun rejects(action:()->Unit){try{action();fail("invalid input accepted")}catch(_:Exception){}}

    @Test fun libraryJsonRoundTripPreservesOnlyLibraryDomain() {
        val library=RoleLibrary(listOf(template()),listOf(example()))
        assertEquals(library,parseRoleLibrary(roleLibraryJson(library)))
        val root=JSONObject(roleLibraryJson(library))
        assertEquals(setOf("format","version","templates","examples"),root.keys().asSequence().toSet())
        assertFalse(root.toString().contains("apiKey"));assertFalse(root.toString().contains("assistantTasks"))
    }
    @Test fun templateSnapshotDoesNotCopyConversationRecordsOrPermissions() {
        val snapshot=templateFromRole(role(),"保存模板")
        val raw=roleLibraryJson(RoleLibrary(listOf(snapshot)))
        assertFalse(raw.contains("真实旧聊天"));assertFalse(raw.contains("旧记忆"));assertFalse(raw.contains("原摘要"))
        assertFalse(raw.contains("fileAssistantEnabled"));assertFalse(raw.contains("quickTaskRecognition"))
        assertEquals(role().rolePreferences,snapshot.preferences)
    }
    @Test fun newRoleUsesNewIdentityAndKeepsAutomationOff() {
        val one=newRoleFromTemplate(template());val two=newRoleFromTemplate(template())
        assertNotEquals(one.id,two.id)
        assertFalse(one.fileAssistantEnabled);assertFalse(one.quickTaskRecognition)
        assertTrue(one.memories.isEmpty());assertTrue(one.assistantTasks.isEmpty());assertTrue(one.sharedEvents.isEmpty())
        assertTrue(one.members.isEmpty());assertTrue(one.sourceCardJson.isBlank());assertTrue(one.automaticSummary.isBlank())
        assertEquals(prefs,one.rolePreferences);assertEquals("你好，小风",one.messages.single().text)
        assertFalse(one.messages.single().mine)
        assertTrue(newRoleFromTemplate(template().copy(greeting="")).messages.isEmpty())
    }
    @Test fun defaultApplyOnlyTargetsVoiceAndLength() {
        assertEquals(setOf("style","examples","replyLength"),defaultTemplateFields(template()))
        assertEquals(setOf("replyLength"),defaultTemplateFields(template().copy(preferences=RolePreferences())))
    }
    @Test fun applyingTemplatePreservesHistoryMemoryIdentityAndComputerSettings() {
        val original=role();val next=applyRoleTemplate(original,template(),defaultTemplateFields(template()))
        assertEquals(original.id,next.id);assertEquals(original.name,next.name);assertEquals(original.persona,next.persona)
        assertEquals(original.messages,next.messages);assertEquals(original.memories,next.memories);assertEquals(original.contextSummary,next.contextSummary)
        assertTrue(next.fileAssistantEnabled);assertTrue(next.quickTaskRecognition)
        assertEquals(original.rolePreferences.address,next.rolePreferences.address)
        assertEquals(prefs.style,next.rolePreferences.style);assertEquals(prefs.examples,next.rolePreferences.examples)
    }
    @Test fun coreFieldsChangeOnlyWhenExplicitlySelectedAndGreetingIsNotReplayed() {
        val original=role();val next=applyRoleTemplate(original,template(),setOf("name","persona","greeting","address"))
        assertEquals(template().name,next.name);assertEquals(template().persona,next.persona);assertEquals(template().greeting,next.greeting)
        assertEquals(original.messages,next.messages);assertEquals("小风",next.rolePreferences.address)
        assertEquals(original.rolePreferences.style,next.rolePreferences.style)
    }
    @Test fun everySelectableFieldCanBeCopiedWithoutChangingUnselectedFields() {
        val original=role()
        for((key,_) in roleTemplateFields){
            val next=applyRoleTemplate(original,template(),setOf(key))
            val full=applyRoleTemplate(original,template(),roleTemplateFields.map {it.first}.toSet())
            assertEquals(roleTemplateFieldValue(full,key),roleTemplateFieldValue(next,key))
            roleTemplateFields.filter {it.first!=key}.forEach {(other,_)->assertEquals(roleTemplateFieldValue(original,other),roleTemplateFieldValue(next,other))}
        }
    }
    @Test fun laterIncomingChatIsPreservedAndConfigurationChangesAreDetectable() {
        val original=role();val snapshot=roleConfiguration(original)
        val later=original.copy(messages=original.messages+ChatMessage(text="后来收到",mine=false))
        assertEquals(snapshot,roleConfiguration(later))
        assertEquals(later.messages,applyRoleTemplate(later,template(),setOf("style")).messages)
        assertNotEquals(snapshot,roleConfiguration(original.copy(persona="另一个设定")))
        assertNotEquals(snapshot,roleConfiguration(original.copy(rolePreferences=prefs)))
    }
    @Test fun groupCannotBeSnapshottedOrHaveCorePersonaOverwritten() {
        val group=role().copy(members=listOf(GroupMember("a","成员","设定")))
        rejects{templateFromRole(group,"群模板")};rejects{applyRoleTemplate(group,template(),setOf("persona"))}
        assertEquals(group.members,applyRoleTemplate(group,template(),setOf("style")).members)
    }
    @Test fun invalidFieldsEmptySelectionAndOversizedEntriesAreRejected() {
        rejects{applyRoleTemplate(role(),template(),emptySet())};rejects{applyRoleTemplate(role(),template(),setOf("apiKey"))}
        rejects{validateRoleTemplate(template().copy(persona="x".repeat(30001)))}
        rejects{validateRoleTemplate(template().copy(title=" "))};rejects{validateRoleExample(example().copy(text="x".repeat(1201)))}
    }
    @Test fun exampleReplacementAndAppendOnlyChangeTheExamplePreference() {
        val original=role();val e=example()
        val replaced=withRoleExample(original,e,false)
        assertEquals(original.copy(rolePreferences=original.rolePreferences.copy(examples=e.text)),replaced)
        assertEquals("旧示例\n\n"+e.text,withRoleExample(original,e,true).rolePreferences.examples)
        rejects{withRoleExample(replaced,e,true)}
        rejects{withRoleExample(original.copy(rolePreferences=prefs.copy(examples="a".repeat(1199))),e,true)}
    }
    @Test fun duplicateNamesAndIdsCannotBeSilentlyOverwritten() {
        val l=RoleLibrary(listOf(template()),listOf(example()))
        rejects{upsertRoleTemplate(l,template(id="other"))};rejects{upsertRoleExample(l,example(id="other"))}
        assertEquals(1,upsertRoleTemplate(l,template().copy(persona="编辑后")).templates.size)
        rejects{validateRoleLibrary(RoleLibrary(listOf(template(),template(title="另一个标题"))))}
    }
    @Test fun libraryCapacityIsBoundedAndOverflowDoesNotMutateSource() {
        val l=RoleLibrary(templates=(0 until 30).map {template(it.toString(),"模板$it")})
        rejects{upsertRoleTemplate(l,template("more","更多"))};assertEquals(30,l.templates.size)
        val e=RoleLibrary(examples=(0 until 100).map {example(it.toString(),"示例$it")})
        rejects{upsertRoleExample(e,example("more","更多"))};assertEquals(100,e.examples.size)
    }
    @Test fun repeatedImportsSkipIdenticalContentAndDoNotDuplicate() {
        val incoming=RoleLibrary(listOf(template()),listOf(example()))
        val first=planRoleLibraryImport(RoleLibrary(),incoming)
        assertEquals(1,first.addedTemplates);assertEquals(1,first.addedExamples)
        assertNotEquals("t",first.merged.templates.single().id)
        val again=planRoleLibraryImport(first.merged,incoming)
        assertEquals(0,again.addedTemplates);assertEquals(0,again.addedExamples);assertEquals(2,again.skipped)
        assertEquals(first.merged,again.merged)
    }
    @Test fun sameTitleDifferentContentIsImportedAsNewAndOriginalRetained() {
        val old=RoleLibrary(listOf(template()),listOf(example()))
        val incoming=RoleLibrary(listOf(template().copy(persona="新内容")),listOf(example().copy(text="不同语气")))
        val plan=planRoleLibraryImport(old,incoming)
        assertEquals(2,plan.merged.templates.size);assertEquals(2,plan.merged.examples.size)
        assertEquals(old.templates.first(),plan.merged.templates.first())
        assertNotEquals(plan.merged.templates[0].id,plan.merged.templates[1].id)
        assertTrue(plan.merged.templates[1].title.contains("导入"));assertTrue(plan.merged.examples[1].title.contains("导入"))
    }
    @Test fun malformedImportsUnknownFieldsAndUnexpectedFormatAreRejected() {
        val raw=JSONObject(roleLibraryJson(RoleLibrary(listOf(template()),listOf(example()))))
        rejects{parseRoleLibrary(raw.put("apiKey","do not import").toString())};raw.remove("apiKey")
        rejects{parseRoleLibrary(raw.put("version",2).toString())};raw.put("version",1)
        val row=raw.getJSONArray("templates").getJSONObject(0)
        rejects{parseRoleLibrary(raw.also {row.put("messages",org.json.JSONArray())}.toString())};row.remove("messages")
        rejects{parseRoleLibrary(raw.also {row.getJSONObject("rolePreferences").put("style",true)}.toString())}
        rejects{parseRoleLibrary("not JSON")}
    }
    @Test fun deletingLibraryRecordDoesNotChangeAppliedRole() {
        val l=RoleLibrary(listOf(template()),listOf(example()))
        val applied=applyRoleTemplate(role(),l.templates.single(),setOf("style","examples"))
        val without=l.copy(templates=emptyList(),examples=emptyList())
        assertTrue(without.templates.isEmpty());assertEquals(prefs.style,applied.rolePreferences.style)
        assertEquals(prefs.examples,applied.rolePreferences.examples)
    }
    @Test fun starterExamplesAreOptInReusableAndDoNotDuplicateOnRepeatedImport() {
        val original=RoleLibrary()
        val plan=planRoleLibraryImport(original,RoleLibrary(examples=starterRoleExamples))
        assertTrue(original.examples.isEmpty());assertEquals(3,plan.addedExamples)
        assertEquals(3,planRoleLibraryImport(plan.merged,RoleLibrary(examples=starterRoleExamples)).skipped)
        assertTrue(starterRoleExamples.all {it.text.length<=1200})
    }
    @Test fun invalidUtf8AndOversizedInputAreRejectedBeforeUse() {
        rejects{decodeRoleLibrary(byteArrayOf(0xc3.toByte(),0x28))}
        rejects{decodeRoleLibrary(ByteArray(MAX_ROLE_LIBRARY_BYTES+1))}
        val l=RoleLibrary(examples=listOf(example()))
        assertEquals(l,decodeRoleLibrary(("\uFEFF"+roleLibraryJson(l)).toByteArray(Charsets.UTF_8)))
    }
    @Test fun importOverCapacityFailsAsAWholeWithoutReplacingExistingEntries() {
        val base=RoleLibrary(examples=(0 until 99).map {example("e$it","示例$it","不同内容$it")})
        rejects{planRoleLibraryImport(base,RoleLibrary(examples=starterRoleExamples))}
        assertEquals(99,base.examples.size)
        assertTrue(base.examples.all {it.text.startsWith("不同内容")})
    }
}
