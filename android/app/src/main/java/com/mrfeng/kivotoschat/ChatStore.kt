package com.mrfeng.kivotoschat
import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
internal data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val mine: Boolean,
    val time: Long = System.currentTimeMillis(),
    val status: String = "complete",
    val detail: String = "",
    val mode: String = "story",
    val stickerId: String = "",
    val speaker: String = "",
    val avatarId: String = "",
    val favorite: Boolean = false,
    val speakerId: String = "",
    val knowledgeCitations:List<KnowledgeCitation> = emptyList(),
    val replyToId:String = "",
    val taskPending:Boolean=false,
    val attachments:List<ChatAttachment> = emptyList(),
    val mentionsUser:Boolean=false,
    val confirmedStoryPosition: StoryPosition? = null,
    val storyRecord: StoryRecord? = null,
    val modeSuggestion: ModeTransitionSuggestion? = null,
    val storyDialogueThrough: Long = 0,
    val strictScene: StrictSceneStamp? = null,
    val sharedPassages:List<PassageSnapshot> = emptyList(),
    val stage:StageFrame? = null,
    val planMark:PlanMark? = null,
    val syncedHistory:Boolean = false,
    val turn:ChatTurn?=null,
    val scriptHidden:Boolean=false,
    val scriptSystem:Boolean=false
)

internal data class Conversation(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val persona: String,
    val messages: List<ChatMessage> = emptyList(),
    val memories: List<MemoryEntry> = emptyList(),
    val greeting: String = "",
    val sourceCardJson: String = "",
    val mode: String = "story",
    val scene: SceneState = SceneState(),
    val sceneHistory: List<SceneState> = emptyList(),
    val sceneProposal: SceneProposal? = null,
    val contextSummary: String = "",
    val summaryDraft: String = "",
    val members: List<GroupMember> = emptyList(),
    val sceneCast: List<GroupMember> = emptyList(),
    val castProposal: CastProposal? = null,
    val fileAssistantEnabled: Boolean = false,
    val avatarId: String = "",
    val sharedEvents: List<SharedEvent> = emptyList(),
    val pendingEvents: List<SharedEvent> = emptyList(),
    val assistantTasks: List<AssistantTask> = emptyList(),
    val quickTaskRecognition: Boolean = false,
    val autoDeleteOldTasks: Boolean = false,
    val autoCompact: Boolean = true,
    val automaticSummary: String = "",
    val summaryThroughId: String = "",
    val disabledComputerCapabilities:Set<String> = emptySet(),
    val contextBudgetChars:Int = 16000,
    val contextKeepMessages:Int = 12,
    val compactLastAttemptAt:Long = 0,
    val compactLastSuccessAt:Long = 0,
    val compactLastError:String = "",
    val rolePreferences:RolePreferences = RolePreferences(),
    val previousCard:CardSnapshot? = null,
    val worldBook:WorldBook = WorldBook(),
    val cloudSharedEvents:Boolean=false,
    val sharedEventSyncPending:Boolean=false,
    val sharedEventSyncError:String="",
    val sharedEventSyncAt:Long=0,
    val sharedEventSyncRetryAt:Long=0,
    val autoRoleRecall:Boolean=true,
    val allowRoleLookup:Boolean=true,
    val knowledgeBook:KnowledgeBook=KnowledgeBook(),
    val pendingMemories:List<MemoryCandidate> = emptyList(),
    val memoryLearning:MemoryLearning=MemoryLearning(),
    val knowledgeCloud:KnowledgeCloud=KnowledgeCloud(),
    val workflowSkills:List<WorkflowSkill> = emptyList(),
    val interaction:InteractionSettings = InteractionSettings(),
    val createdAt:Long=System.currentTimeMillis(),
    val temporary:Boolean=false,
    val worldline: Worldline = Worldline(),
    val sceneConfirmedAt: Long = 0,
    val confirmedScenePosition: StoryPosition? = null,
    val contactCard: ContactCard = ContactCard(),
    val moments: List<RoleMoment> = emptyList(),
    val branchHistory: BranchHistory = BranchHistory(),
    val affinityScore: Int? = null,
    val senderOwner:String="",val senderEpoch:Long=0,
    val stagePortraits:Map<String,String> = emptyMap(),
    val stageStyle:String="step",val stageRoute:StageRoute?=null,
    val stagePreset:String="",val stageOutfit:Int=0,
    val compactMemory:Boolean=true,
    val scriptContactDetached:Boolean=false,
    val contextResetAt:Long=0
)

// Prototype storage. The UI only commits changes after the atomic write succeeds.
// Replace this repository with Room as search and memory records are introduced.
internal interface ConversationStorage {
    suspend fun load(): List<Conversation>
    suspend fun save(conversations: List<Conversation>)
}

internal class ChatStore(private val context: Context) : ConversationStorage {
    private val file = AtomicFile(File(context.filesDir, "conversations-v1.json"))
    private companion object { val writes = Mutex() }
    init { DeviceSenderFence.open(context) }

    override suspend fun load(): List<Conversation> = writes.withLock { withContext(Dispatchers.IO) {
        val bytes = try { file.readFully() } catch (_: java.io.FileNotFoundException) {
            return@withContext listOf(Conversation(name = "优香", persona = "认真、细心，称呼用户为老师。"))
        }
        val array = JSONArray(bytes.toString(Charsets.UTF_8))
        DeviceSenderFence.reconcile(conversationsFromJson(array).mapIndexed { index, room ->
            val legacy = array.getJSONObject(index).optJSONObject("memoryLearning")?.has("defaultsVersion") != true
            if (legacy && room.memoryLearning.enabled && !room.temporary) {
                backfillRoleMemory(room,300)
            } else room
        })
    } }

    override suspend fun save(conversations: List<Conversation>) = writes.withLock { withContext(Dispatchers.IO) {
        val rows = projectedMessages(context,DeviceSenderFence.reconcile(conversations))
        val stream = file.startWrite()
        try {
            val writer=stream.bufferedWriter(Charsets.UTF_8)
            writer.write("[")
            rows.forEachIndexed{index,room->
                if(index>0)writer.write(",")
                writer.write(conversationsToJson(listOf(room)).getJSONObject(0).toString())
            }
            writer.write("]")
            writer.flush()
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    } }
}





internal fun conversationsFromJson(array: JSONArray): List<Conversation> = List(array.length()) { index ->
            val item = array.getJSONObject(index)
            val messages = item.getJSONArray("messages")
            Conversation(item.getString("id"), item.getString("name"), item.getString("persona"),
                List(messages.length()) { i ->
                    val m = messages.getJSONObject(i)
                    ChatMessage(m.getString("id"), m.getString("text"), m.getBoolean("mine"), m.getLong("time"), m.optString("status", "complete"), m.optString("detail", ""), normalizeMode(m.optString("mode", "story")), m.optString("stickerId", ""), m.optString("speaker", ""), m.optString("avatarId", ""), m.optBoolean("favorite", false), m.optString("speakerId", ""),knowledgeCitationsFromJson(m.optJSONArray("knowledgeCitations")),m.optString("replyToId",""),m.optBoolean("taskPending",false),chatAttachmentsFromJson(m.optJSONArray("attachments")),m.optBoolean("mentionsUser",false),storyPositionFromJson(m.optJSONObject("confirmedStoryPosition")),storyRecordFromJson(m.optJSONObject("storyRecord")),readModeTransition(m.optJSONObject("modeSuggestion"),normalizeMode(m.optString("mode","story"))),m.optLong("storyDialogueThrough").coerceAtLeast(0), strictSceneStampFromJson(m.optJSONObject("strictScene")),readPassages(m.optJSONArray("passages")),stageFrame(m.optJSONObject("stage")).takeIf{!m.getBoolean("mine")&&m.optString("mode")=="story"&&m.optString("status")!="withdrawn"},readPlanMark(m.optJSONObject("planMark")),m.optBoolean("syncedHistory"),ChatTurn.read(m.optJSONObject("turn")),m.optBoolean("scriptHidden"),m.optBoolean("scriptSystem"))
                }, memoriesFromJson(if (item.has("memories")) item.getJSONArray("memories") else null),
                item.optString("greeting", ""), item.optString("sourceCardJson", ""), normalizeMode(item.optString("mode", "story")), sceneFromJson(item.optJSONObject("scene")), sceneHistoryFromJson(item.optJSONArray("sceneHistory")), proposalFromJson(item.optJSONObject("sceneProposal")), item.optString("contextSummary", ""), item.optString("summaryDraft", ""), membersFromJson(item.optJSONArray("members")), membersFromJson(item.optJSONArray("sceneCast")), castProposalFromJson(item.optJSONObject("castProposal")), item.optBoolean("fileAssistantEnabled", false), item.optString("avatarId", ""), sharedEventsFromJson(item.optJSONArray("sharedEvents")), pendingEventsFromJson(item.optJSONArray("pendingEvents")), tasksFromJson(item.optJSONArray("assistantTasks")),item.optBoolean("quickTaskRecognition",false) && item.optBoolean("fileAssistantEnabled",false),item.optBoolean("autoDeleteOldTasks",false),item.optBoolean("autoCompact",true),item.optString("automaticSummary", "").take(2000),item.optString("summaryThroughId", ""),disabledAssistantCapabilities(item),readContextBudget(item.optInt("contextBudgetChars",16000)),readContextKeep(item.optInt("contextKeepMessages",12)),item.optLong("compactLastAttemptAt",0).coerceIn(0,253402300799999L),item.optLong("compactLastSuccessAt",0).coerceIn(0,253402300799999L),item.optString("compactLastError","").take(300),rolePreferencesFromConversation(item),previousCardFromJson(item),worldBookFromConversation(item),item.optBoolean("cloudSharedEvents",false),item.optBoolean("sharedEventSyncPending",false),item.optString("sharedEventSyncError","").take(300),item.optLong("sharedEventSyncAt",0).coerceIn(0,253402300799999L),item.optLong("sharedEventSyncRetryAt",0).coerceIn(0,253402300799999L),item.optBoolean("autoRoleRecall",true),item.optBoolean("allowRoleLookup",true),knowledgeBookFromConversation(item),pendingMemoriesFromConversation(item),memoryLearningFromConversation(item),knowledgeCloudFromConversation(item),workflowSkillsFromJson(item.optJSONArray("workflowSkills")),interactionFromJson(item.optJSONObject("interaction")),item.optLong("createdAt",0).coerceAtLeast(0),item.optBoolean("temporary",false),worldlineFromJson(item.optJSONObject("worldline")),item.optLong("sceneConfirmedAt").coerceAtLeast(0),storyPositionFromJson(item.optJSONObject("confirmedScenePosition")),
                contactCardFromJson(item.optJSONObject("contactCard")), roleMomentsFromJson(item.optJSONArray("moments")),
                branchHistoryFromJson(item.optJSONObject("branchHistory")), validatedAffinityScore(item.opt("affinityScore")),item.optString("senderOwner"),item.optLong("senderEpoch"),stagePortraits(item.optJSONObject("stagePortraits")),
                item.optString("stageStyle").takeIf{it=="linear" || it=="short"} ?: "step",readStageRoute(item.optJSONObject("stageRoute")),item.optString("stagePreset").take(100),item.optInt("stageOutfit").coerceIn(0,63),item.optBoolean("compactMemory",true),item.optBoolean("scriptContactDetached",false),item.optLong("contextResetAt"))
        }

internal fun conversationsToJson(conversations: List<Conversation>): JSONArray {
        val array = JSONArray()
        conversations.forEach { c ->
            val messages = JSONArray()
            c.messages.forEach { m -> messages.put(JSONObject().put("id", m.id)
                .put("scriptHidden",true.takeIf{m.scriptHidden}).put("scriptSystem",true.takeIf{m.scriptSystem}).put("turn",m.turn?.json()).put("syncedHistory",m.syncedHistory).put("planMark",m.planMark?.json()).put("stage",m.stage?.takeUnless{m.status=="withdrawn"}?.json()).put("text", m.text).put("mentionsUser",m.mentionsUser).put("confirmedStoryPosition",m.confirmedStoryPosition?.json()).put("storyRecord",m.storyRecord?.json()).put("modeSuggestion",m.modeSuggestion?.json()).put("storyDialogueThrough",m.storyDialogueThrough.takeIf{it>0}).put("strictScene", m.strictScene?.json()).put("mine", m.mine).put("time", m.time).put("status", m.status).put("detail", m.detail).put("mode", m.mode).put("stickerId", m.stickerId).put("speaker", m.speaker).put("avatarId", m.avatarId).put("favorite", m.favorite).put("speakerId", m.speakerId).put("knowledgeCitations",knowledgeCitationsJson(m.knowledgeCitations)).put("passages",if(m.sharedPassages.isEmpty())null else passageRows(m.sharedPassages)).put("replyToId",m.replyToId).put("taskPending",m.taskPending).put("attachments",chatAttachmentsJson(m.attachments))) }
            array.put(JSONObject().put("knowledgeCloud",knowledgeCloudJson(c.knowledgeCloud)).put("pendingMemories",pendingMemoriesJson(c.pendingMemories)).put("memoryLearning",memoryLearningJson(c.memoryLearning)).put("knowledgeBook",knowledgeBookJson(c.knowledgeBook)).put("id", c.id).put("name", c.name)
                .put("autoRoleRecall",c.autoRoleRecall).put("allowRoleLookup",c.allowRoleLookup).put("cloudSharedEvents",c.cloudSharedEvents).put("sharedEventSyncPending",c.sharedEventSyncPending).put("sharedEventSyncError",c.sharedEventSyncError).put("sharedEventSyncAt",c.sharedEventSyncAt).put("sharedEventSyncRetryAt",c.sharedEventSyncRetryAt).put("worldBook",worldBookJson(c.worldBook)).put("previousCard",c.previousCard?.let(::cardSnapshotJson) ?: JSONObject.NULL).put("rolePreferences",rolePreferencesJson(c.rolePreferences)).put("disabledComputerCapabilities",JSONArray(c.disabledComputerCapabilities.sorted())).put("contextBudgetChars",c.contextBudgetChars).put("contextKeepMessages",c.contextKeepMessages).put("compactLastAttemptAt",c.compactLastAttemptAt).put("compactLastSuccessAt",c.compactLastSuccessAt).put("compactLastError",c.compactLastError).put("autoCompact",c.autoCompact).put("compactMemory",c.compactMemory).put("scriptContactDetached",c.scriptContactDetached).put("contextResetAt",c.contextResetAt).put("automaticSummary",c.automaticSummary).put("summaryThroughId",c.summaryThroughId).put("autoDeleteOldTasks",c.autoDeleteOldTasks).put("createdAt",c.createdAt).put("temporary",c.temporary).put("worldline",c.worldline.json()).put("sceneConfirmedAt",c.sceneConfirmedAt).put("confirmedScenePosition",c.confirmedScenePosition?.json()).put("interaction",interactionJson(c.interaction)).put("workflowSkills",workflowSkillsJson(c.workflowSkills)).put("assistantTasks", tasksJson(c.assistantTasks)).put("pendingEvents", sharedEventsJson(c.pendingEvents)).put("sharedEvents", sharedEventsJson(c.sharedEvents)).put("avatarId", c.avatarId).put("fileAssistantEnabled", c.fileAssistantEnabled).put("quickTaskRecognition",c.fileAssistantEnabled && c.quickTaskRecognition).put("persona", c.persona).put("messages", messages).put("memories", memoriesToJson(c.memories))
                .put("stagePreset",c.stagePreset).put("stageOutfit",c.stageOutfit).put("stageStyle",c.stageStyle).put("stageRoute",c.stageRoute?.json())
                .put("stagePortraits",if(c.stagePortraits.isEmpty())null else stagePortraitsJson(c.stagePortraits)).put("affinityScore", c.affinityScore).put("senderOwner",c.senderOwner).put("senderEpoch",c.senderEpoch)
                .put("contactCard", contactCardJson(c.contactCard)).put("moments", roleMomentsJson(c.moments))
                .put("branchHistory", c.branchHistory.takeUnless { it == BranchHistory() }?.json())
                .put("greeting", c.greeting).put("sourceCardJson", c.sourceCardJson).put("mode", c.mode)
                .put("castProposal", c.castProposal?.let { castProposalJson(it) } ?: JSONObject.NULL).put("sceneCast", membersToJson(c.sceneCast)).put("members", membersToJson(c.members)).put("contextSummary", c.contextSummary).put("summaryDraft", c.summaryDraft)
                .put("sceneProposal", c.sceneProposal?.let { proposalToJson(it) } ?: JSONObject.NULL).put("scene", sceneToJson(c.scene)).put("sceneHistory", JSONArray(c.sceneHistory.map { sceneToJson(it) })))
        }
        return array
}
