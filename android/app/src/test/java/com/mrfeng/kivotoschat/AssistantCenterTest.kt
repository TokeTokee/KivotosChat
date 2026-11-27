package com.mrfeng.kivotoschat

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class AssistantCenterTest {
    private fun chat()=Conversation(name="阿罗娜",persona="",mode="dialogue",fileAssistantEnabled=true)
    private fun refuses(action:()->Unit){try{action();fail("Expected refusal")}catch(_:Exception){}}
    @Test fun oldConversationsDefaultToExistingCapabilitiesAndBudgets() {
        val data=conversationsToJson(listOf(chat()));val raw=data.getJSONObject(0)
        for(key in listOf("disabledComputerCapabilities","contextBudgetChars","contextKeepMessages","compactLastAttemptAt","compactLastSuccessAt","compactLastError"))raw.remove(key)
        val c=conversationsFromJson(data).single()
        assertTrue(c.disabledComputerCapabilities.isEmpty());assertEquals(16000,c.contextBudgetChars);assertEquals(12,c.contextKeepMessages)
        workflowKinds.keys.filterNot{it=="python"}.forEach {requireAssistantCapability(c,it)}
    }
    @Test fun capabilitySettingsPersistPerConversationAndCanBeReenabled() {
        val original=chat();val other=chat().copy(name="普拉娜")
        val disabled=withAssistantCapability(original,"files",false)
        refuses{requireAssistantCapability(disabled,"computer_files")}
        requireAssistantCapability(other,"computer_files");requireAssistantCapability(disabled,"computer_web")
        val restored=conversationsFromJson(conversationsToJson(listOf(disabled,other)))
        assertEquals(disabled,restored[0]);assertTrue(restored[1].disabledComputerCapabilities.isEmpty())
        requireAssistantCapability(withAssistantCapability(disabled,"files",true),"computer_files")
    }
    @Test fun desktopAndHistoryAliasesMapToTheirActualCategories() {
        val disabled=withAssistantCapability(withAssistantCapability(chat(),"history",false),"desktop",false)
        for(kind in listOf("computer_snapshots","computer_restore","computer_desktop","computer_operation"))refuses{requireAssistantCapability(disabled,kind)}
        requireAssistantCapability(disabled,"computer_documents")
        refuses{requireAssistantCapability(chat().copy(fileAssistantEnabled=false),"text")}
    }
    @Test fun invalidCapabilityDataIsNotSilentlyEnabled() {
        refuses{readDisabledCapabilities(JSONArray().put("unknown"))}
        refuses{readDisabledCapabilities(JSONArray().put("files").put("files"))}
        refuses{withAssistantCapability(chat(),"exec",true)}
        refuses{disabledAssistantCapabilities(org.json.JSONObject().put("disabledComputerCapabilities","files"))}
    }
    @Test fun disabledWorkflowStepDoesNotRemoveOldTasksOrCreateNewOnes() {
        val base=withAssistantCapability(chat().copy(autoDeleteOldTasks=true),"research",false)
        val old=(1..20).map {AssistantTask(name="旧任务$it",input="参考资料",instruction="整理",members=emptyList(),mode="dialogue",status="completed")}
        val c=base.copy(assistantTasks=old);val template=workflowTemplate("research")
        val config=ApiConfig(baseUrl="https://example.test/assistant-vm/v1",model="openclaw/main",apiKey="local-test-only")
        refuses{newComputerWorkflow(c,template.first,template.second,config)}
        assertEquals(old,c.assistantTasks)
    }
    @Test fun privateEnvironmentUsesTheExistingStoreValueWithoutHostFallback() {
        assertEquals("助手独立桌面",assistantEnvironmentLabel("private"));assertEquals("主电脑",assistantEnvironmentLabel("host"))
        refuses{assistantEnvironmentLabel("vm")}
    }
    @Test fun invalidImportedBudgetsUseBoundedCompatibleDefaults() {
        val data=conversationsToJson(listOf(chat()));data.getJSONObject(0).put("contextBudgetChars",Int.MAX_VALUE).put("contextKeepMessages",-1)
        val c=conversationsFromJson(data).single();assertEquals(16000,c.contextBudgetChars);assertEquals(12,c.contextKeepMessages)
    }
    @Test fun intentAnalysisReceivesTheSameDisabledCapabilityPolicy() {
        val c=withAssistantCapability(chat(),"files",false)
        val system=taskIntentMessages(c,"请在电脑创建测试文件").first().content
        assertTrue(system.contains(assistantCapabilityReference(c)))
        assertTrue(system.contains("不选择停用工具"))
    }
    @Test fun connectionInspectionChecksTheAlreadyBoundInstallationAndNode() {
        val id=PrivateDesktopIdentity(PRIVATE_VM_ID,"81ed90c6-b15f-450a-ab84-9189db5bb33b","a".repeat(64))
        val config=ApiConfig(baseUrl="https://example.test/assistant-vm/v1",model="openclaw/main",apiKey="local-test-only")
        val binding=privateDesktopBinding(config,id)
        requireAssistantIdentity(binding,config,id)
        refuses{requireAssistantIdentity(binding,config,id.copy(nodeId="b".repeat(64)))}
        refuses{requireAssistantIdentity(binding,config,id.copy(installId=java.util.UUID.randomUUID().toString()))}
        refuses{requireAssistantIdentity(binding,config.copy(apiKey="another-local-test-token"),id)}
    }
}
