package com.mrfeng.kivotoschat
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class DesktopConnectionsTest {
 private val host=ApiConfig("https://example.test/assistant","h".repeat(32),"openclaw/main",false)
 private val guest=ApiConfig("https://example.test/assistant-vm","g".repeat(32),"openclaw/main",false)
 private val identity=PrivateDesktopIdentity(PRIVATE_VM_ID,"81ed90c6-b15f-450a-ab84-9189db5bb33b","a".repeat(64))
 private fun proof()=identity.json().put("schema","kivotos-private-environment-v1").put("environment","private-vm").put("source","bridge-verified").put("hardwareVerified",true)
 private fun task()=AssistantTask(name="创建文件",input="参考",instruction="创建txt文件",mode="dialogue",members=emptyList(),executor="openclaw",kind="computer_files",status="queued",attempts=0)
 private fun denied(block:()->Unit){try{block();fail("Expected rejection")}catch(_:IllegalArgumentException){}}
 @Test fun verifiedGuestIdentityRequiresExpectedVmAndLiveBridgeProof(){assertEquals(identity,parsePrivateDesktopIdentity(proof()));for(patch in listOf(proof().put("vmId","other"),proof().put("source","assistant"),proof().put("hardwareVerified",false),proof().put("nodeId","short")))denied{parsePrivateDesktopIdentity(patch)}}
 @Test fun identityPinBindsEndpointAndToken(){val binding=privateDesktopBinding(guest,identity);assertTrue(binding.matches(guest));assertFalse(binding.matches(host));assertFalse(binding.matches(guest.copy(apiKey="changed".repeat(8))));assertFalse(binding.json().toString().contains(guest.apiKey))}
 @Test fun waitingTaskKeepsItsOriginalComputerAcrossSaveAndBackup(){val pinned=pinTaskComputer(task(),host);assertEquals(remoteTaskEndpoint(host),pinned.computerEndpoint);assertEquals(pinned,tasksFromJson(tasksJson(listOf(pinned))).single());requireTaskComputer(pinned,host,"host");denied{requireTaskComputer(pinned,guest,"private")}}
 @Test fun newGuestTaskCannotBeSentToHostAfterSwitch(){val pinned=pinTaskComputer(task(),guest);requireTaskComputer(pinned,guest,"private");denied{requireTaskComputer(pinned,host,"host")}}
 @Test fun oldUnboundPendingTaskOnlyRunsOnExplicitHostSelection(){requireTaskComputer(task(),host,"host");denied{requireTaskComputer(task(),guest,"private")}}
 @Test fun oldSubmittedTaskStillUsesItsOriginalRemoteEndpoint(){val old=task().copy(remoteTaskId="c5a923b3-6f4f-42e1-8654-59a98e44e769",remoteEndpoint=remoteTaskEndpoint(host));requireTaskComputer(old,guest,"private");denied{validateRemoteIdentity(old,guest)}}
 @Test fun regularChatTasksDoNotAcquireAComputerDestination(){requireTaskComputer(task().copy(executor="direct"),guest,"private")}
 @Test fun unknownComputerDestinationCannotBeImported(){val row=tasksJson(listOf(task().copy(computerEndpoint="http://example.test/assistant/v1")));denied{tasksFromJson(row)}}
 @Test fun oldSerializedTasksRemainCompatible(){val row=tasksJson(listOf(task()));row.getJSONObject(0).remove("computerEndpoint");assertEquals("",tasksFromJson(row).single().computerEndpoint)}
 @Test fun privateUrlUsesExistingHttpsServerWithoutCopyingTheHostToken(){assertEquals("https://example.test/assistant-vm",privateDesktopDefaultUrl(host));assertEquals(host.apiKey,"h".repeat(32))}
 @Test fun guestRouteCannotBeMislabelledAsMainComputer(){validateHostDesktopConfig(host);denied{validateHostDesktopConfig(guest)}}
 @Test fun guestEntryMustUseItsDedicatedRoute(){denied{privateDesktopDraft(guest.copy(baseUrl="https://example.test/assistant-other"),host)}}
}
