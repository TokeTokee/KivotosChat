package com.mrfeng.kivotoschat

import android.content.Context
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection

internal data class DeviceSyncSettings(
    val tier: Int = 1, val code: String = "", val desktop: String = "",
    val server: String = "", val token: String = "", val autoFiles: Boolean = false, val paused: Boolean = false,
    val panAddress: String = "", val scope:SyncScope = SyncScope(), val stageWifi:Boolean=false, val stageServer:Boolean=false, val relayOnly:Boolean=false
) {
    fun stageAllowed(cloud:Boolean)=if(cloud)tier==3&&stageServer else tier>=2&&stageWifi
    fun json() = JSONObject().put("tier", tier).put("code", code).put("desktop", desktop).put("server", server).put("token", token)
        .put("relayOnly",relayOnly).put("scope",scope.json()).put("panAddress", panAddress).put("autoFiles", autoFiles).put("paused", paused)
}

internal data class DeviceRows(val room: List<Conversation>, val edges: List<RoleRelationship>,
    val userPosts: Map<String,List<RoleMoment>> = emptyMap(), val chapters: Map<String,String> = emptyMap(), val shared:Map<String,String> = emptyMap(), val userAvatar:String="", val fileRouting:Map<String,String> = emptyMap())

internal fun DeviceRows.hasSameSource(other: DeviceRows) =
    room === other.room && edges === other.edges && userPosts == other.userPosts && chapters == other.chapters && shared==other.shared && userAvatar==other.userAvatar && fileRouting==other.fileRouting

internal suspend fun saveDeviceRooms(old: DeviceRows, next: DeviceRows, current: () -> DeviceRows,
    save: suspend (List<Conversation>) -> Unit) {
    if (next.room == old.room) return
    save(next.room)
    val latest = current()
    if (!old.hasSameSource(latest)) {
        save(latest.room)
        error("写入期间本机资料已更新，保留本机修改并稍后继续同步。")
    }
}
internal data class SyncRow(val key: String, val value: JSONObject?)
internal data class SyncEvent(val key: String, val at: Long, val side: String, val value: JSONObject?, val bioOnly:Boolean=false) {
    fun json() = JSONObject().put("key", key).put("at", at).put("side", side).put("value", value ?: JSONObject.NULL)
}

private const val SYNC_LIMIT = 1024 * 1024
private const val DEVICE_BLOCK = 512 * 1024
private const val DEVICE_FILE_MAX = 4L * 1024 * 1024 * 1024
private const val DEVICE_AUTO_MAX = 32L * 1024 * 1024
private const val SWAP_LIMIT = 64 * 1024 * 1024
private val syncCode = Regex("[a-f0-9]{64}")
private val syncId = Regex("[a-zA-Z0-9_-]{1,80}")
private const val syncSegment = "/[a-zA-Z0-9_-]{1,80}"
private val syncPath = Regex("(?:(?:world|room)$syncSegment|(?:message|memory|relationship|chapter|grant|filepref|addon|reset|pref|transfer|calendar|wlore|wref|lore|reference|review|study|media)(?:$syncSegment){2}|post(?:$syncSegment){3}|(?:comment|like)(?:$syncSegment){4})")
private val random = SecureRandom()
private val hexDigits = "0123456789abcdef"
private fun ByteArray.hex() = buildString(size * 2) {
    for (b in this@hex) { val i = b.toInt() and 255; append(hexDigits[i ushr 4]); append(hexDigits[i and 15]) }
}
private fun sha(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
private fun hmac(key: ByteArray, value: ByteArray) = Mac.getInstance("HmacSHA256").run {
    init(SecretKeySpec(key, "HmacSHA256"))
    doFinal(value).hex()
}

private val recordKinds = listOf("world","room","message","memory","relationship") + socialKinds + "grant" + contextKinds + "filepref" + "addon"
private fun syncOrder(key: String) = recordKinds.indexOf(key.substringBefore('/'))
private fun JSONObject.copyFields(vararg keys: String) = JSONObject().also { out -> keys.forEach { key ->
    if (has(key)) out.put(key, get(key))
} }
private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
private fun JSONArray.strings() = (0 until length()).map { getString(it) }
private fun events(raw: JSONArray): List<SyncEvent> {
    require(raw.length() <= 150000) { "同步记录过多" }
    return raw.objects().map { row ->
        val key = row.getString("key")
        val at = row.getLong("at")
        val side = row.getString("side")
        require(syncPath.matches(key) && at in 1..(System.currentTimeMillis() + 86400000) &&
            side in setOf("android", "desktop") && (row.has("value") && (row.isNull("value") || row.optJSONObject("value") != null))) {
            "同步记录格式无效或设备时间错误"
        }
        SyncEvent(key, at, side, row.optJSONObject("value"))
    }
}

private fun scopedRows(state:DeviceRows,scope:SyncScope,side:String):List<SyncRow>{
    val sel=scope.selection(side)
    val worlds=state.room.filter{sel.has(it.id)}.map{it.worldline.id}.toSet()
    val addonRows=if(sel.roles==null && "addons" in sel.groups)state.shared.filterKeys{it.startsWith("addon/")}.map{SyncRow(it.key,JSONObject(it.value))} else emptyList()
    if(sel.groups.size==1 && "addons" in sel.groups)return addonRows
    return (syncRows(state,includeRoutingDefaults=scope.source!="merge")+addonRows).filter{row->
        val pieces=row.key.split('/')
        scope.permits(side,row.key,row.value) && (sel.roles==null || pieces[0] !in setOf("world","chapter","post","like","comment","wref","wlore","study","media") || pieces[1] in worlds)
    }.map{row->
        val value=row.value
        when{
            value==null -> row
            row.key.startsWith("world/") && "world" !in sel.groups -> SyncRow(row.key,value.copyFields("id","name").put("dependencyOnly",true))
            row.key.startsWith("room/")->{
                if("story" !in sel.groups)value.remove("stageRoute")
                if("profile" in sel.groups)row else SyncRow(row.key,value.copyFields("id","name","world","stageRoute","temporary","temporaryMode").put("dependencyOnly",true))
            }
            else->row
        }
    }
}

internal fun syncRows(state: DeviceRows, includeRoutingDefaults:Boolean=false): List<SyncRow> = buildList {
    val eligible = state.room
    (state.fileRouting["default"] ?: "wifi".takeIf{includeRoutingDefaults})?.let { add(SyncRow("filepref/global/default",JSONObject().put("id","default").put("backend",it))) }
    for(role in eligible)(state.fileRouting["room:"+role.id] ?: "".takeIf{includeRoutingDefaults})?.let { add(SyncRow("filepref/room/"+role.id,JSONObject().put("id",role.id).put("backend",it))) }
    worldlines(eligible).forEach { add(SyncRow("world/${it.id}", it.json())) }
    for (role in eligible) {
        if(role.senderEpoch>0 && (role.senderOwner=="phone" || Regex("[a-f0-9]{12}").matches(role.senderOwner)))
            add(SyncRow("grant/${role.id}/${role.senderEpoch}",JSONObject().put("id",role.senderEpoch.toString()).put("owner",role.senderOwner)))
        val free=role.interaction.kind=="world"
        add(SyncRow("room/${role.id}", JSONObject()
            .put("id", role.id).apply { if(role.temporary)put("temporary",true).put("temporaryMode",role.mode) }.put("world", role.worldline.id).put("name", role.name).put("persona", role.persona)
            .put("greeting", role.greeting).put("bio", role.contactCard.introduction).put("fileAssistantEnabled",role.fileAssistantEnabled).put("loreEnabled",role.worldBook.enabled).put("quickTaskRecognition",role.quickTaskRecognition)
            .put("signature", role.contactCard.signature).put("palette", role.contactCard.palette)
            .put("affinityScore", role.affinityScore ?: JSONObject.NULL)
            .put("createdAt", role.createdAt)
            .put("freeWorld",free).put("stagePreset",role.stagePreset).put("stageOutfit",role.stageOutfit).put("stageStyle",role.stageStyle).put("stageRoute",role.stageRoute?.json() ?: JSONObject.NULL)
            .put("present",JSONArray(if(free)role.interaction.actors.filter { it.present }.map { it.id } else role.members.map { it.id }))
            .put("members", if(free)JSONArray(role.interaction.actors.map { actorJson(it).copyFields("id","name","persona","location") }) else JSONArray(membersToJson(role.members).objects().map { it.copyFields("id", "name", "persona") }))))
        val citationCache=mutableMapOf<KnowledgeCitation,PassageSnapshot?>()
        fun passage(c:KnowledgeCitation):PassageSnapshot?=citationCache.getOrPut(c){
            val chunk=resolveKnowledgeCitation(role.knowledgeBook,c)?:return@getOrPut null
            val doc=role.knowledgeBook.documents.find{it.id==c.docId}?:return@getOrPut null
            PassageSnapshot(c.docId,c.title,doc.text.indexOf(chunk.text).coerceAtLeast(0),chunk.text)
        }
        for (message in role.messages) {
            if (message.status !in setOf("complete", "proactive", "withdrawn") && message.detail != STORY_SCENE_RECORD || message.taskPending) continue
            val value = JSONObject().put("id", message.id).put("text", message.text).put("mine", message.mine)
                .put("time", message.time).put("scriptHidden",true.takeIf{message.scriptHidden}).put("scriptSystem",true.takeIf{message.scriptSystem}).put("turn",message.turn?.json()).put("mode", message.mode).put("speaker", message.speaker)
                .put("replyToId", message.replyToId).put("favorite", message.favorite)
                .put("status", if (message.status == "withdrawn") "revoked" else message.status)
                .put("detail", message.detail.takeIf { it == STORY_SCENE_RECORD || it=="chat-quote" }.orEmpty())
                .put("mentionsUser", message.mentionsUser).put("speakerId", message.speakerId)
                .put("confirmedStoryPosition", message.confirmedStoryPosition?.json())
                .put("stage",message.stage?.takeUnless{message.status=="withdrawn"}?.json())
                .put("planMark",message.planMark?.json()).put("storyRecord", message.storyRecord?.json()).put("strictScene", message.strictScene?.json())
            if(message.status!="withdrawn"){
                if(message.knowledgeCitations.isNotEmpty())value.put("knowledgeCitations",knowledgeCitationsJson(message.knowledgeCitations))
                val quotes=message.sharedPassages.ifEmpty{message.knowledgeCitations.mapNotNull(::passage)}
                if(quotes.isNotEmpty())value.put("passages",passageRows(quotes))
            }
            add(SyncRow("message/${role.id}/${message.id}", value))
        }
        for (memory in memoriesToJson(role.memories).objects()) add(SyncRow("memory/${role.id}/${memory.getString("id")}", memory))
    }
    val people = relationshipNames(eligible).keys
    for (edge in state.edges.filter { it.first in people && it.second in people }) {
        val oriented = edge.oriented(minOf(edge.first, edge.second))
        add(SyncRow("relationship/${oriented.first}/${oriented.second}", relationshipsJson(listOf(oriented)).getJSONObject(0)))
    }
    addAll(socialRows(state));addAll(contextRows(state))
}.filter { syncPath.matches(it.key) }

internal fun mergeDeviceRows(state: DeviceRows, changes: List<SyncEvent>, storedWorlds: JSONObject, deletedPosts: Set<String> = emptySet()): DeviceRows {
    val rooms = state.room.associateByTo(linkedMapOf()) { it.id }
    val worlds = worldlines(state.room).associateByTo(linkedMapOf()) { it.id }
    storedWorlds.keys().forEach { id -> storedWorlds.optJSONObject(id)?.let {
        if (id !in worlds || id == BASE_WORLDLINE && state.room.none { room -> room.worldline.id == id })
            worldlineFromJson(it).takeIf { row -> row.id == id }?.let { row -> worlds[id] = row }
    } }
    val routing = state.fileRouting.toMutableMap()
    var edges = state.edges
    val messageBuffers=mutableMapOf<String,MutableMap<String,ChatMessage>>()
    for (change in changes.sortedBy { syncOrder(it.key) }) {
        val parts = change.key.split('/')
        val type = parts[0]
        if (type in socialKinds || type in contextKinds) continue
        val owner = parts[1]
        val id = parts.getOrNull(2).orEmpty()
        val value = change.value
        if(change.bioOnly){
            rooms[owner]?.let{role->rooms[owner]=role.copy(contactCard=role.contactCard.copy(introduction=value!!.getString("bio").take(1200)))}
            continue
        }
        if (value != null) {
            require(if (type == "relationship") value.optString("first") == owner && value.optString("second") == id
                else value.optString("id") == id.ifEmpty { owner }) { "同步记录编号不匹配" }
        }
        when (type) {
            "filepref" -> if(value!=null){
                val backend=value.getString("backend")
                require(backend in setOf("wifi","openclaw","hermes","wifi-openclaw","wifi-hermes") || owner=="room" && backend.isEmpty())
                when {
                    owner=="global" && id=="default" -> routing["default"]=backend
                    owner=="room" && rooms.containsKey(id) -> routing["room:"+id]=backend
                    else -> error("文件助手设置缺少会话")
                }
            }
            "world" -> if (value != null) {
                val old = worlds[owner]
                if(old!=null && value.optBoolean("dependencyOnly"))continue
                val world = worldlineFromJson(value).let {
                    if (!value.has("affinityEnabled")) it.copy(affinityEnabled = old?.affinityEnabled == true) else it
                }
                require(world.id == owner) { "世界线编号无效" }
                worlds[owner] = world
                storedWorlds.put(owner, world.json())
                rooms.replaceAll { _, room -> if (room.worldline.id == owner) room.copy(worldline = world) else room }
            }
            "room" -> if (value != null) {
                val world = worlds[value.getString("world")] ?: error("等待世界线记录")
                val old = rooms[owner]
                require(old == null || old.worldline.id == world.id) { "会话属于另一世界线" }
                if(old!=null && value.optBoolean("dependencyOnly")){
                    rooms[owner]=old.copy(temporary=value.optBoolean("temporary",old.temporary),stageRoute=if(value.has("stageRoute"))readStageRoute(value.optJSONObject("stageRoute")) else old.stageRoute)
                    continue
                }
                val name = value.getString("name").trim().take(80)
                require(name.isNotEmpty()) { "会话名称无效" }
                val isTemporary=value.optBoolean("temporary",old?.temporary==true)
                val role = old ?: Conversation(id = owner, name = name, persona = "", mode = if(isTemporary && value.optString("temporaryMode")=="story")"story" else "dialogue", worldline = world, autoRoleRecall = !isTemporary, allowRoleLookup = !isTemporary)
                val members = membersFromJson(value.optJSONArray("members")).take(50).map { member ->
                    val existing = role.members.find { it.id == member.id }
                    member.copy(avatarId = existing?.avatarId.orEmpty())
                }
                val card = role.contactCard
                val score = when {
                    !value.has("affinityScore") -> role.affinityScore
                    value.isNull("affinityScore") -> null
                    else -> validatedAffinityScore(value.opt("affinityScore")) ?: role.affinityScore
                }
                rooms[owner] = role.copy(temporary=value.optBoolean("temporary",role.temporary),quickTaskRecognition=value.optBoolean("fileAssistantEnabled",role.fileAssistantEnabled) && value.optBoolean("quickTaskRecognition",role.quickTaskRecognition),fileAssistantEnabled=value.optBoolean("fileAssistantEnabled",role.fileAssistantEnabled),worldBook=role.worldBook.copy(enabled=value.optBoolean("loreEnabled",role.worldBook.enabled)),name = name, persona = value.optString("persona").take(16000), greeting = value.optString("greeting").take(1000),
                    contactCard = card.copy(introduction = (value.opt("bio") as? String)?.take(1200) ?: card.introduction,
                        signature = (value.opt("signature") as? String)?.take(100) ?: card.signature,
                        palette = (value.opt("palette") as? String)?.takeIf { it in setOf("blue", "violet", "green") } ?: card.palette),
                    stagePreset=value.optString("stagePreset",role.stagePreset).take(100),
                    stageOutfit=value.optInt("stageOutfit",role.stageOutfit).coerceIn(0,63),
                    stageStyle=value.optString("stageStyle").takeIf{it=="linear"||it=="step"||it=="short"}?:role.stageStyle,
                    stageRoute=if(value.has("stageRoute"))readStageRoute(value.optJSONObject("stageRoute")) else role.stageRoute,
                    affinityScore = score,mode=if(value.optBoolean("freeWorld"))"story" else role.mode,
                    createdAt = value.optLong("createdAt").coerceAtLeast(0), members = if(value.optBoolean("freeWorld")) emptyList() else members,
                    interaction=if(value.optBoolean("freeWorld")){
                        val locations=value.optJSONArray("members")?.objects()?.associate{it.getString("id") to it.optString("location").take(100)}.orEmpty()
                        val present=value.optJSONArray("present")?.strings()?.toSet()?:members.map { it.id }.toSet()
                        role.interaction.copy(kind="world",enabled=true,actors=members.map { m->
                            (role.interaction.actors.find { it.id==m.id }?:InteractionActor(m.id,m.name,m.persona)).copy(name=m.name,persona=m.persona.take(6000),present=m.id in present,location=locations[m.id].orEmpty())
                        })
                    }else if(value.has("freeWorld") && role.interaction.kind=="world")InteractionSettings() else role.interaction)
            }
            "message" -> {
                val role = rooms[owner] ?: if (value == null) continue else error("等待会话记录")
                val indexed=messageBuffers.getOrPut(owner){role.messages.associateByTo(linkedMapOf()){it.id}}
                val existing = indexed[id]
                if (value == null) indexed.remove(id) else {
                    val mode = value.getString("mode")
                    require(mode == "dialogue" || mode == "story") { "消息模式无效" }
                    val message = existing ?: ChatMessage(id = id, text = "", mine = value.getBoolean("mine"), syncedHistory = true)
                    indexed[id] = message.copy(scriptHidden=value.optBoolean("scriptHidden"),scriptSystem=value.optBoolean("scriptSystem"),text = value.getString("text"), mine = value.getBoolean("mine"), time = value.getLong("time"), turn=ChatTurn.read(value.optJSONObject("turn"))?:existing?.turn,
                        status = when {
                            value.optString("status") == "revoked" -> "withdrawn"
                            value.optString("status") == "proactive" || existing?.status == "proactive" -> "proactive"
                            else -> "complete"
                        }, detail = value.optString("detail").takeIf { it == STORY_SCENE_RECORD || it=="chat-quote" }.orEmpty(),
                        stage=stageFrame(value.optJSONObject("stage")).takeIf{!value.optBoolean("mine")&&value.optString("mode")=="story"&&value.optString("status")!="revoked"},
                        sharedPassages=if(value.has("passages"))readPassages(value.optJSONArray("passages"))else message.sharedPassages,
                        knowledgeCitations=if(value.has("knowledgeCitations"))knowledgeCitationsFromJson(value.optJSONArray("knowledgeCitations"))else message.knowledgeCitations,
                        mode = mode, speaker = value.optString("speaker").take(80), replyToId = value.optString("replyToId").take(80),
                        favorite = value.optBoolean("favorite"), mentionsUser = value.optBoolean("mentionsUser"), speakerId = value.optString("speakerId"),
                        confirmedStoryPosition = storyPositionFromJson(value.optJSONObject("confirmedStoryPosition")),
                        planMark = readPlanMark(value.optJSONObject("planMark")),
                        storyRecord = storyRecordFromJson(value.optJSONObject("storyRecord")),
                        strictScene = strictSceneStampFromJson(value.optJSONObject("strictScene")))
                }

            }
            "grant" -> if(value!=null){
                val epoch=id.toLongOrNull()?:error("交接版本无效")
                val next=value.getString("owner")
                require(epoch in 1..9007199254740991L && epoch.toString()==id && (next=="phone"||Regex("[a-f0-9]{12}").matches(next)))
                val role=rooms[owner]?:error("等待角色记录")
                if(epoch>role.senderEpoch || epoch==role.senderEpoch && next>role.senderOwner)rooms[owner]=role.copy(senderOwner=next,senderEpoch=epoch)
            }
            "memory" -> {
                val role = rooms[owner] ?: if (value == null) continue else error("等待会话记录")
                val next = role.memories.filterNot { it.id == id } + memoriesFromJson(value?.let { JSONArray().put(it) })
                rooms[owner] = role.copy(memories = next)
            }
            "relationship" -> {
                if (value != null) {
                    val first = rooms[owner]
                    val second = rooms[id]
                    require(when {
                        owner == RELATIONSHIP_USER -> second != null
                        id == RELATIONSHIP_USER -> first != null
                        else -> first != null && second?.worldline?.id == first.worldline.id
                    }) { "关系无法关联到同一世界线" }
                }
                val changeEdge = value?.let { readRelationships(JSONArray().put(it).toString()).single() }
                    ?: RoleRelationship(owner, id, "")
                edges = updateRelationships(edges, changeEdge.copy(label = changeEdge.label.take(60), firstView = changeEdge.firstView.take(500),
                    secondView = changeEdge.secondView.take(500), source = changeEdge.source.take(300)))
            }
        }
    }
    for((owner,rows) in messageBuffers){
        rooms[owner]?.let{role->val removed=role.messages.map{it.id}.filterNot(rows::containsKey).toSet(); rooms[owner]=role.copy(messages=rows.values.sortedWith(ChatOrder.comparator.thenBy{it.id})).withoutFloors(removed)}
    }
    val shared=state.shared.toMutableMap()
    for(e in changes.filter{it.key.startsWith("addon/")}){
        require(Regex("addon/[0-9a-f]{64}/(?:0|[0-9a-f]{64}-[1-9][0-9]{0,3})").matches(e.key))
        val v=e.value
        if(v==null)shared.remove(e.key) else{
            require(v.opt("body") is String && v.getString("body").length<=32000 && v.optString("id")==e.key.substringAfterLast('/') && Regex("[0-9a-f]{64}").matches(v.optString("revision")) && v.optInt("count") in 1..1024)
            shared[e.key]=v.toString()
        }
    }
    return mergeContext(mergeSocial(state.copy(shared=shared,room = rooms.values.toList(),edges = edges,fileRouting=routing), changes.filter { it.key.substringBefore('/') in socialKinds },worlds.keys,deletedPosts),changes.filter{it.key.substringBefore('/') in contextKinds},worlds.keys)
}

private data class DeviceKeys(val pair: String, val lan: ByteArray, val cipher: SecretKeySpec)
private fun deviceKeys(code: String): DeviceKeys {
    require(syncCode.matches(code)) { "请输入电脑上的完整配对码" }
    return DeviceKeys(sha("kivotos-pair-v1:$code").hex(), sha("kivotos-lan-v1:$code"),
        SecretKeySpec(sha("kivotos-data-v1:$code"), "AES"))
}

internal fun pairingCheck(code:String):String? = if(syncCode.matches(code))
    deviceKeys(code).pair.take(8).uppercase(java.util.Locale.ROOT).chunked(4).joinToString("-") else null

private fun seal(key: DeviceKeys, id: String, payload: Any, file: Boolean = false): JSONObject {
    val nonce = ByteArray(12).also(random::nextBytes)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key.cipher, GCMParameterSpec(128, nonce))
    cipher.updateAAD("android:$id".toByteArray())
    val encoded = Base64.encodeToString(nonce + cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    return JSONObject().put("id", id).put("data", encoded).put("file", file)
}

private fun decryptDevicePacket(key: DeviceKeys, row: JSONObject): String {
    val id = row.getString("id")
    val encoded = row.getString("data")
    require(syncCode.matches(id) && encoded.length <= 950000) { "同步数据格式无效" }
    val bytes = Base64.decode(encoded, Base64.DEFAULT)
    require(bytes.size >= 28)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key.cipher, GCMParameterSpec(128, bytes, 0, 12))
    cipher.updateAAD("desktop:$id".toByteArray())
    return cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
}
private fun unseal(key: DeviceKeys, row: JSONObject): List<SyncEvent> =
    // The authenticated packet identifies the sender. Each record keeps its original writer for conflict resolution.
    events(JSONArray(decryptDevicePacket(key, row)))

internal fun deviceLanAddress(value: String): InetSocketAddress {
    val match = Regex("([0-9]{1,3}(?:\\.[0-9]{1,3}){3})(?::([0-9]{1,5}))?").matchEntire(value)
        ?: error("请输入电脑显示的局域网 IP 和端口")
    val parts = match.groupValues[1].split('.').map(String::toInt)
    require(parts.all { it in 0..255 } && (parts[0] == 10 || parts[0] == 172 && parts[1] in 16..31 ||
        parts[0] == 192 && parts[1] == 168 || parts[0] == 169 && parts[1] == 254)) { "只允许局域网地址" }
    val port = match.groupValues[2].ifEmpty { "18766" }.toInt()
    require(port in 1..65535) { "电脑端口无效" }
    return InetSocketAddress(java.net.InetAddress.getByAddress(parts.map(Int::toByte).toByteArray()), port)
}

@Suppress("DEPRECATION")
private fun localWifiNetwork(context: Context): android.net.Network? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    return (listOfNotNull(manager.activeNetwork) + manager.allNetworks).distinct().firstOrNull { net ->
        manager.getNetworkCapabilities(net)?.let { capabilities ->
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } == true
    }
}
internal fun wifiPeerAddress(context:Context):String? {
    val network=localWifiNetwork(context)?:return null
    return context.getSystemService(ConnectivityManager::class.java)?.getLinkProperties(network)?.linkAddresses
        ?.firstOrNull{it.address is java.net.Inet4Address}?.address?.hostAddress
}
private fun localWifiSocket(context: Context): Socket =
    localWifiNetwork(context)?.socketFactory?.createSocket() ?: Socket()

internal suspend fun findSyncDesktop(context: Context, settings: DeviceSyncSettings, timeoutMillis:Long=30000, trySaved:Boolean=true): String = withContext(Dispatchers.IO) {
    val keys = deviceKeys(settings.code)
    val key = keys.lan
    val network = localWifiNetwork(context) ?: error("请先连接 Wi-Fi")
    // Prefer a signed direct handshake; some home routers suppress UDP broadcasts.
    if(trySaved && settings.desktop.isNotBlank() && runCatching { deviceLanAddress(settings.desktop) }.isSuccess) {
        val reachable=try { probeDevice(context,settings.desktop,keys,false).optBoolean("probe") }
            catch(e:java.io.IOException){false}
            catch(e:IllegalArgumentException){false}
            catch(e:org.json.JSONException){false}
        if(reachable)return@withContext settings.desktop
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
    }
    val nonce = ByteArray(16).also(SecureRandom()::nextBytes).hex()
    val query = "KIVOTOS-FIND-1 $nonce ${hmac(key, "find:$nonce".toByteArray())}".toByteArray()
    val expected = "KIVOTOS-HERE-1 ${hmac(key, "here:$nonce".toByteArray())}".toByteArray()
    val destinations = mutableSetOf(java.net.InetAddress.getByName("255.255.255.255"))
    val manager = context.getSystemService(ConnectivityManager::class.java)
    manager?.getLinkProperties(network)?.interfaceName?.let { name ->
        java.net.NetworkInterface.getByName(name)?.interfaceAddresses?.mapNotNullTo(destinations) { it.broadcast }
    }
    runCatching { deviceLanAddress(settings.desktop) }.getOrNull()?.address?.let(destinations::add)
    java.net.DatagramSocket().use { socket ->
        network.bindSocket(socket)
        socket.broadcast = true
        socket.soTimeout = 450
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMillis
        var sendAt = 0L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= sendAt) {
                var sent = false
                for (ip in destinations) {
                    try { socket.send(java.net.DatagramPacket(query, query.size, ip, 18766)); sent = true }
                    catch (_: java.io.IOException) { }
                }
                check(sent) { "Wi-Fi 无法发送发现请求，请使用电脑连接信息" }
                sendAt = now + 1000
            }
            val response = java.net.DatagramPacket(ByteArray(160), 160)
            try { socket.receive(response) } catch (_: java.net.SocketTimeoutException) { continue }
            if (response.port == 18766 && MessageDigest.isEqual(expected, response.data.copyOf(response.length))) {
                val address = "${response.address.hostAddress}:18766"
                if (runCatching { deviceLanAddress(address) }.isSuccess) return@withContext address
            }
        }
        error("未找到已配对电脑。请确认已配对的电脑客户端已打开、同步未暂停，并在双端连接诊断核对配对校验号。公共 Wi-Fi 可能限制设备互访，也可粘贴连接信息直连。")
    }
}

internal fun sameDeviceSubnet(local: ByteArray, peer: ByteArray, prefix: Int): Boolean {
    if (local.size != 4 || peer.size != 4 || prefix !in 1..32) return false
    return (0 until prefix).all { bit ->
        ((local[bit / 8].toInt() xor peer[bit / 8].toInt()) and (128 ushr (bit % 8))) == 0
    }
}

// Android hosts the tethered network. Bind its downstream interface explicitly
// even when Wi-Fi remains the default network.
private fun panSource(peer: java.net.InetAddress): java.net.InetAddress {
    val interfaces = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
    return interfaces.filter { nic ->
        val name = nic.name.lowercase()
        nic.isUp && (name.startsWith("bt") || name.startsWith("bnep") || name.startsWith("bluetooth"))
    }.flatMap { it.interfaceAddresses }.firstOrNull {
        sameDeviceSubnet(it.address.address, peer.address, it.networkPrefixLength.toInt())
    }?.address ?: throw java.io.IOException("未找到对应的蓝牙网络接口。请打开蓝牙网络共享，让电脑加入 PAN，并核对蓝牙地址。")
}

private fun phoneSyncVersion(context:Context):String =
    context.packageManager.getPackageInfo(context.packageName,0).versionName.orEmpty()

private fun probeDevice(context:Context,address:String,keys:DeviceKeys,pan:Boolean):JSONObject =
    lanExchange(context,address,keys,JSONObject().put("pair",keys.pair).put("side","android")
        .put("probe",true).put("clientVersion",phoneSyncVersion(context)),pan)

internal suspend fun verifyComputerInvite(context: Context, invite: DeviceConnectionInfo): String = withContext(Dispatchers.IO) {
    require(deviceLanAllowed(context)) { "请先允许局域网访问。" }
    val reply = probeDevice(context, invite.address, deviceKeys(invite.code), false)
    require(reply.optBoolean("probe")) { "电脑没有返回配对回执，请更新电脑客户端。" }
    reply.optString("desktopVersion").takeIf { it.matches(Regex("[0-9.]{1,30}")) }.orEmpty()
}

internal suspend fun diagnoseDeviceLink(context: Context, settings: DeviceSyncSettings): String = withContext(Dispatchers.IO) {
    if (!deviceLanAllowed(context)) return@withContext "缺少权限 · 请点「允许局域网访问」后重试。"
    val lines = mutableListOf("本机 Android 客户端 · "+phoneSyncVersion(context))
    pairingCheck(settings.code)?.let { lines+="本页配对校验号 · "+it+"（可与电脑核对）" }
    val manager=context.getSystemService(ConnectivityManager::class.java)
    val links=localWifiNetwork(context)?.let{manager?.getLinkProperties(it)}?.linkAddresses.orEmpty()
        .filter{it.address is java.net.Inet4Address && it.address.hostAddress!=null}
    if(links.isNotEmpty()){
        lines+="手机 Wi-Fi · "+links.joinToString("、"){it.address.hostAddress.orEmpty()+"/"+it.prefixLength}
        runCatching{deviceLanAddress(settings.desktop)}.getOrNull()?.let{ endpoint->
            lines+="当前测试的电脑 · "+settings.desktop
            if(links.none{sameDeviceSubnet(it.address.address,endpoint.address.address,it.prefixLength)})
                lines+="电脑地址与手机 Wi-Fi 不在同一子网。会自动重新查找已配对电脑，也可以点「查找电脑并同步」。"
        }
    }
    if (settings.paused) lines += "自动同步已暂停，本次只检查连接。"
    for ((pan, address) in listOf(false to settings.desktop, true to settings.panAddress)) {
        val label = if (pan) "蓝牙 PAN" else "Wi-Fi"
        if (address.isBlank()) { lines += "$label · 未填写电脑地址"; continue }
        if (!pan && localWifiNetwork(context) == null) { lines += "Wi-Fi · 手机未连接 Wi-Fi"; continue }
        try {
            deviceLanAddress(address)
            val keys = deviceKeys(settings.code)
            val verified=probeDevice(context,address,keys,pan)
            lines += if (verified.optBoolean("probe")) "$label · 端口可达，双端配对验证通过 · 电脑版本 "+verified.optString("desktopVersion").takeIf{it.matches(Regex("[0-9.]{1,30}"))}.orEmpty().ifBlank{"对端未提供"} else "$label · 电脑未支持诊断，请更新客户端"
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            lines += "$label · " + when {
                e is java.io.IOException && e.message.orEmpty().startsWith("已连到电脑端口") -> deviceLanProblem(e)
                e is java.net.SocketTimeoutException -> "已收到回执头，但传输未完成。请重试并查看电脑诊断。"
                e.cause is java.net.ConnectException -> "连接失败，请核对电脑地址、监听状态和防火墙。"
                e.cause is java.net.SocketTimeoutException -> "连接超时。请在电脑运行诊断；设备隔离或入站防火墙均可能造成超时。"
                else -> e.message.orEmpty().take(160)
            }
        }
    }
    lines.joinToString("\n")
}

private fun privateLanCipher(keys:DeviceKeys,mode:Int,nonce:ByteArray,side:String):Cipher{
    val material=MessageDigest.getInstance("SHA-256").digest("kivotos-private-lan-v1:".toByteArray()+keys.lan)
    return Cipher.getInstance("AES/GCM/NoPadding").apply{
        init(mode,SecretKeySpec(material,"AES"),GCMParameterSpec(128,nonce))
        updateAAD(side.toByteArray())
    }
}

private class IncompleteLanReply(received: Int, expected: Int) :
    java.io.IOException("电脑回执传输中断（$received / $expected 字节），将从已确认的记录继续。")

@Volatile private var pacedReplyAddress = ""

private fun lanExchange(context: Context, desktop: String, keys: DeviceKeys, payload: JSONObject, pan: Boolean = false): JSONObject {
    val paced = pacedReplyAddress == desktop
    return try {
        lanExchangeFrame(context, desktop, keys, payload, pan, paced)
    } catch (error: IncompleteLanReply) {
        if (paced) throw error
        pacedReplyAddress = desktop
        // Replay the same batch IDs with a fresh transport nonce. A partial frame never advances the ledger.
        lanExchangeFrame(context, desktop, keys, payload, pan, true)
    }
}

private fun lanExchangeFrame(context: Context, desktop: String, keys: DeviceKeys, payload: JSONObject, pan: Boolean, paced: Boolean): JSONObject {
    val privateCall=payload.optBoolean("scopeHello") || payload.has("assistant")
    fun encoded(bytes:ByteArray)=Base64.encodeToString(bytes,Base64.NO_WRAP)
    val nonce=ByteArray(12).also(random::nextBytes)
    val outer=if(privateCall){
        val sealed=privateLanCipher(keys,Cipher.ENCRYPT_MODE,nonce,"phone").doFinal(payload.toString().toByteArray())
        val split=sealed.size-16
        val envelope=JSONObject().put("iv",encoded(nonce)).put("data",encoded(sealed.copyOfRange(0,split))).put("tag",encoded(sealed.copyOfRange(split,sealed.size)))
        JSONObject().put("pair",keys.pair).put("side","android").put("privateLan",envelope)
    }else payload.put("nonce",encoded(nonce))
    if (paced) outer.put("pacedReply", true)
    val body=outer.toString().toByteArray()
    require(body.size <= SYNC_LIMIT)
    val endpoint = deviceLanAddress(desktop)
    return (if (pan) Socket() else localWifiSocket(context)).use { socket ->
        if (pan) socket.bind(InetSocketAddress(panSource(endpoint.address), 0))
        try { socket.connect(endpoint, 2500) }
        catch (error: java.io.IOException) {
            throw java.io.IOException("无法连接电脑 ${desktop}。请核对电脑地址、电脑「设备同步 → 允许本应用通过防火墙」及 Wi-Fi 设备互访。", error)
        }
        socket.soTimeout = when {
            payload.optJSONObject("assistant")?.optString("action") == "wifi-backend-reply" -> 120000
            pan || payload.has("assistant") -> 20000
            else -> 4500
        }
        val stamp = System.currentTimeMillis() / 1000
        val signature = hmac(keys.lan, "request:$stamp:".toByteArray() + body)
        socket.getOutputStream().apply { write("${body.size} $stamp $signature\n".toByteArray()); write(body); flush() }
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        var header = ""
        while (header.length < 120) {
            val next = try { input.readUnsignedByte() }
            catch (error: java.io.EOFException) {
                throw java.io.IOException("已到达电脑，但配对未通过。请重新复制完整配对码，并核对两端系统时间。", error)
            } catch (error: java.net.SocketTimeoutException) {
                throw java.io.IOException("已连到电脑端口，但电脑未返回配对回执。请确认 Windows KivotosChat 正在运行。", error)
            }
            if (next == '\n'.code) break
            header += next.toChar()
        }
        val parts = header.split(' ')
        val windowed = paced && parts.size == 3 && parts[2] == "window8k"
        require((parts.size == 2 || windowed) && syncCode.matches(parts[1])) { "电脑配对失败" }
        val size = parts[0].toInt()
        require(size in 1..SYNC_LIMIT)
        val raw = ByteArray(size)
        var received = 0
        while (received < size) {
            val end = if (windowed) minOf(received + 8192, size) else size
            while (received < end) {
                val count = try { input.read(raw, received, end - received) }
                    catch (_: java.net.SocketTimeoutException) { throw IncompleteLanReply(received, size) }
                if (count < 0) throw IncompleteLanReply(received, size)
                received += count
            }
            if (windowed) socket.getOutputStream().write(6)
        }
        val actual = hmac(keys.lan, "response:$signature:".toByteArray() + raw)
        require(MessageDigest.isEqual(actual.toByteArray(), parts[1].toByteArray())) { "电脑回执签名不匹配" }
        val response=JSONObject(raw.toString(Charsets.UTF_8))
        if(!privateCall)response else {
            val envelope=response.getJSONObject("privateLan")
            fun decoded(field:String)=Base64.decode(envelope.getString(field),Base64.NO_WRAP)
            val iv=decoded("iv");val tag=decoded("tag")
            require(iv.size==12 && tag.size==16){"电脑加密回执无效"}
            JSONObject(privateLanCipher(keys,Cipher.DECRYPT_MODE,iv,"desktop").doFinal(decoded("data")+tag).toString(Charsets.UTF_8))
        }
    }
}

internal fun deviceSyncUrl(server: String): URL {
    val url = URL(server)
    require(url.protocol == "https" && url.host.isNotBlank() && url.path in listOf("", "/") &&
        url.userInfo == null && url.query == null && url.ref == null) { "请输入 HTTPS 服务器根地址" }
    return URL(url, "/cloud/workshop/device-sync")
}

private fun cloudExchange(settings: DeviceSyncSettings, payload: JSONObject): JSONObject {
    val scope = if(payload.optBoolean("scopeMailbox")) "control" else payload.optString("scopeRev")
    val wire = if(scope.isEmpty())payload else JSONObject(payload.toString()).apply {
        put("pair",sha("kivotos-scope-v1:"+getString("pair")+":"+scope).hex())
        remove("scopeRev");remove("scopeMailbox")
    }
    val raw = wire.toString().toByteArray()
    require(raw.size <= SYNC_LIMIT)
    val started=System.currentTimeMillis()
    val connection = deviceSyncUrl(settings.server).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 5000
        connection.readTimeout = 9000
        connection.requestMethod = "POST"
        connection.setRequestProperty("Authorization", "Bearer ${settings.token}")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.doOutput = true
        connection.setFixedLengthStreamingMode(raw.size)
        connection.outputStream.use { it.write(raw) }
        require(connection.responseCode == 200) { "服务器同步 HTTP ${connection.responseCode}" }
        ChatOrder.observeRelay(connection.date,started)
        return JSONObject(connection.inputStream.use { readBounded(it, SYNC_LIMIT) }.toString(Charsets.UTF_8))
    } finally { connection.disconnect() }
}

// An empty exchange checks the configured relay without publishing, importing or acknowledging data.
internal suspend fun checkPairingRelay(settings: DeviceSyncSettings, invite: DeviceConnectionInfo) = withContext(Dispatchers.IO) {
    require(settings.tier == 3 && settings.server.isNotBlank() && settings.token.isNotBlank())
    val payload = JSONObject().put("pair", deviceKeys(invite.code).pair).put("side", "android")
        .put("put", JSONArray()).put("check", JSONArray()).put("ack", JSONArray())
    val reply = cloudExchange(settings, payload)
    require(listOf("accepted", "done", "received").all { reply.optJSONArray(it) != null }) { "服务器同步接口格式无效" }
}

internal class DeviceSyncStore(private val context: Context) {
    private val packPrefs=context.getSharedPreferences("manual-stage-sync-v2",Context.MODE_PRIVATE)
    private fun packRun(pair:String):JSONObject? = packPrefs.getString(pair,null)?.let(::JSONObject)
        ?.takeIf{System.currentTimeMillis()-it.optLong("at")<86400000}
    private fun saveRun(pair:String,run:JSONObject){packPrefs.edit().putString(pair,run.toString()).apply()}
    suspend fun startPackSync(settings:DeviceSyncSettings,cloud:Boolean)=withContext(Dispatchers.IO){
        require(!settings.paused&&settings.tier>=(if(cloud)3 else 2)&&settings.code.isNotBlank()){"请先保存配对设置并继续同步。"}
        val invite=DeviceConnectionInfo(settings.desktop,settings.code)
        if(cloud){
            require(settings.server.isNotBlank()&&settings.token.isNotBlank()){"请先填写服务器地址和访问令牌。"}
            checkPairingRelay(settings,invite)
        }else{
            require(settings.tier!=3||!settings.relayOnly){"当前仅使用服务器，请先切换为 Wi-Fi 优先。"}
            require(settings.desktop.isNotBlank()){"请先配对电脑。"}
            verifyComputerInvite(context,invite)
            val keys=deviceKeys(settings.code)
            val res=lanExchange(context,settings.desktop,keys,JSONObject().put("pair",keys.pair).put("side","android").put("put",JSONArray()).put("check",JSONArray()).put("ack",JSONArray()))
            require(res.optJSONArray("done")!=null){"未收到电脑的 Wi-Fi 同步回执。"}
        }
        saveRun(deviceKeys(settings.code).pair,JSONObject().put("type","stageRequest").put("id",java.util.UUID.randomUUID().toString()).put("at",System.currentTimeMillis()).put("cloud",cloud).put("notify",true))
    }
    private fun acceptPackRequest(pair:String,data:JSONObject,cloud:Boolean){
        val id=data.optString("id");val at=data.optLong("at")
        if(!fileId.matches(id)||data.opt("cloud")!=cloud||System.currentTimeMillis()-at !in -60000L until 86400000L)return
        val prior=packRun(pair)
        if(prior!=null&&(prior.optLong("at")>at||prior.optLong("at")==at&&prior.optString("id")>=id))return
        saveRun(pair,JSONObject().put("at",at).put("id",id).put("cloud",cloud).put("notify",false))
    }
    private var acceptedLanBatch = ""
    private var acceptedUntil = 0L

    private val journalMutex = Mutex()
    private val settingsFile = ApiConfigStore(context, "device-sync-settings.enc", "kivotos-device-sync-v1")
    private fun atomic(name: String) = AtomicFile(File(context.noBackupFilesDir, "device-sync/$name"))
    private fun read(file: AtomicFile) = try {
        JSONObject(file.openRead().use { readBounded(it, 96 * 1024 * 1024) }.toString(Charsets.UTF_8))
    } catch (_: java.io.FileNotFoundException) { JSONObject() }
    private fun write(file: AtomicFile, data: JSONObject) {
        val output = file.startWrite()
        try {
            output.write(data.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }
    fun load(): DeviceSyncSettings = (settingsFile.readJson() ?: JSONObject()).let {
        DeviceSyncSettings(it.optInt("tier", deviceTier(context)).coerceIn(1, 3), it.optString("code"), it.optString("desktop"),
            it.optString("server"), it.optString("token"), it.optBoolean("autoFiles"), it.optBoolean("paused"), it.optString("panAddress"), SyncScope.read(it.optJSONObject("scope")),relayOnly=it.optBoolean("relayOnly"))
    }
    suspend fun history(): List<DeviceSyncReport> = withContext(Dispatchers.IO) {
        read(atomic("activity.json")).optJSONArray("rows")?.objects()?.map { row ->
            DeviceSyncReport(row.optLong("at"), row.optString("route"), row.optInt("pending"), row.optLong("bytes"), row.optInt("files"), row.optString("problem"),row.optBoolean("relay"))
        } ?: emptyList()
    }
    suspend fun log(report: DeviceSyncReport): List<DeviceSyncReport> = withContext(Dispatchers.IO) {
        journalMutex.withLock {
        val old = history()
        val next = appendDeviceReport(old, report)
        if (next !== old) write(atomic("activity.json"), JSONObject().put("rows", JSONArray(next.map { it.json() })))
        next
        }
    }
    suspend fun clearHistory() = withContext(Dispatchers.IO) { journalMutex.withLock { write(atomic("activity.json"), JSONObject()) } }
    private val fileId = Regex("[a-f0-9-]{36}")
    private fun filePath(id: String, partial: Boolean = false): File {
        require(fileId.matches(id)) { "无效的文件编号" }
        val directory = File(context.noBackupFilesDir, "device-files")
        check(directory.isDirectory || directory.mkdirs()) { "无法创建文件目录" }
        return File(directory, id + if (partial) ".part" else ".blob")
    }
    private fun fileIndex(settings: DeviceSyncSettings) = if(settings.code.isBlank())atomic("files-unpaired.json") else atomic("files-${deviceKeys(settings.code).pair}.json")
    private fun fileRows(settings: DeviceSyncSettings) = read(fileIndex(settings)).optJSONArray("rows")?.objects()?.toMutableList() ?: mutableListOf()
    private fun saveFiles(settings: DeviceSyncSettings, rows: List<JSONObject>) = write(fileIndex(settings), JSONObject().put("rows", JSONArray(rows)))
    suspend fun files(settings: DeviceSyncSettings): List<JSONObject> = withContext(Dispatchers.IO) {
        fileRows(settings).filterNot { it.optBoolean("removed") }.map { file ->
            val id = file.getString("id")
            val ready = filePath(id).isFile
            file.put("ready", ready).put("offset", if (ready) file.getLong("size") else filePath(id, true).length())
        }
    }
    private fun fingerprint(input: InputStream, output: java.io.OutputStream? = null): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        while (true) {
            val len = input.read(buffer)
            if (len < 0) break
            size += len
            require(size <= DEVICE_FILE_MAX) { "文件超过 4 GiB" }
            digest.update(buffer, 0, len)
            output?.write(buffer, 0, len)
        }
        return size to digest.digest().hex()
    }
    private var deliveryScanKey=""
    private var deliveryScanAt=0L
    private fun appendSavedDeliveries(rows:MutableList<JSONObject>,rooms:List<Conversation>,plan:SyncScope,settings:DeviceSyncSettings):Boolean{
        val now=android.os.SystemClock.elapsedRealtime()
        val scanKey=settings.code+plan.rev
        if(deliveryScanKey==scanKey && now-deliveryScanAt<30000L)return false
        val store=localDeliveryStore(context)
        val known=rows.mapTo(hashSetOf()){it.getString("id")}
        var added=0
        var slots=1000-rows.count{!it.optBoolean("removed")}
        for(room in rooms){
            if(!plan.allowsFile("phone",room.id))continue
            for(record in store.list(room.id)){
                if(record.mode !in plan.phone.groups)continue
                val source=room.messages.find{it.id==record.messageId}
                val actor=fileActor(room,id=source?.speakerId.orEmpty())
                for(item in record.files){
                    if(added>=6||slots<=0)return added>0
                    val id=java.util.UUID.nameUUIDFromBytes(("delivery/"+room.id+"/"+record.id+"/"+item.name+"/"+item.hash).toByteArray()).toString()
                    if(!known.add(id))continue
                    val bytes=try{store.read(record,item).bytes}catch(_:java.io.IOException){continue}catch(_:IllegalArgumentException){continue}
                    val target=android.util.AtomicFile(filePath(id))
                    val stream=target.startWrite()
                    try{stream.write(bytes);target.finishWrite(stream)}catch(e:Exception){target.failWrite(stream);throw e}
                    rows+=JSONObject().put("id",id).put("room",room.id).put("mode",record.mode).put("created",record.created)
                        .put("name",item.name).put("digest",item.hash).put("size",item.size).put("owner","android")
                        .put("auto",item.size<=DEVICE_AUTO_MAX).put("ready",true).put("artifact",true)
                        .put("actorId",actor.id).put("actorName",actor.name)
                    slots--;added++
                }
            }
        }
        deliveryScanKey=scanKey;deliveryScanAt=now
        return added>0
    }
    private fun appendChatFiles(rows:MutableList<JSONObject>,rooms:List<Conversation>,plan:SyncScope,auto:Boolean):Boolean{
        val known=rows.mapTo(hashSetOf()){it.getString("id")}
        var slots=1000-rows.count{!it.optBoolean("removed")}
        var changed=false
        for(room in rooms){
            if(!plan.allowsFile("phone",room.id))continue
            for(message in room.messages.asReversed()){
                if(!message.mine || message.syncedHistory || message.status!="complete" || message.attachments.isEmpty() ||
                    message.mode !in plan.phone.groups)continue
                for((index,attachment) in message.attachments.withIndex()){
                    if(slots<=0)return changed
                    val id=java.util.UUID.nameUUIDFromBytes("chat-file/${room.id}/${message.id}/$index".toByteArray()).toString()
                    if(!known.add(id))continue
                    val bytes=attachment.text.toByteArray(Charsets.UTF_8)
                    val target=filePath(id)
                    val temp=filePath(id,true)
                    java.io.FileOutputStream(temp).use{it.write(bytes);it.fd.sync()}
                    check(temp.renameTo(target)){"保存消息附件副本失败"}
                    rows.add(JSONObject().put("id",id).put("name",attachment.name).put("size",bytes.size)
                        .put("digest",MessageDigest.getInstance("SHA-256").digest(bytes).hex())
                        .put("messageId",message.id).put("owner","android").put("created",message.time)
                        .put("auto",auto && bytes.size<=DEVICE_AUTO_MAX).put("ready",true).put("room",room.id).put("mode",message.mode))
                    changed=true
                    slots--
                }
            }
        }
        return changed
    }
    suspend fun readChatFile(settings:DeviceSyncSettings,id:String,room:String):ChatAttachment=withContext(Dispatchers.IO){
        val card=fileRows(settings).firstOrNull{it.optString("room")==room && it.optString("id")==id && !it.optBoolean("removed")}
            ?: error("找不到此会话的文件")
        val file=filePath(id)
        require(file.isFile){"请先下载文件原件。"}
        val name=card.getString("name")
        val ext=name.substringAfterLast('.').lowercase()
        require(ext in officeAttachmentExtensions || ext in setOf("txt","md","json","log","csv","tsv")){"此格式可另存后查看。"}
        if(ext in officeAttachmentExtensions){
            require(file.length()<=12L*1024*1024){"文件过大，请从文件入口选择片段。"}
            prepareChatAttachment(name,file.readBytes())
        }else{
            val content=file.inputStream().use{readAssistantText(it)}
            ChatAttachment(if(ext=="log")name.take(115)+".txt" else name.take(120),content)
        }
    }
    suspend fun share(settings: DeviceSyncSettings, uri: Uri, auto: Boolean, room: String, mode: String) = withContext(Dispatchers.IO) {
        val rows = fileRows(settings)
        require(rows.count { !it.optBoolean("removed") } < 1000) { "设备文件列表已满" }
        val id = java.util.UUID.randomUUID().toString()
        val real = filePath(id)
        val temp = filePath(id, true)
        val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }.orEmpty().take(255).ifBlank { uri.lastPathSegment?.substringAfterLast('/')?.take(255)?.ifBlank { "共享文件" } ?: "共享文件" }
        try {
            val fingerprint = context.contentResolver.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(temp).use { output -> fingerprint(input, output).also { output.fd.sync() } }
            } ?: error("无法读取原件")
            check(temp.renameTo(real)) { "无法保存文件原件" }
            rows.add(JSONObject().put("id", id).put("name", name).put("size", fingerprint.first).put("digest", fingerprint.second)
                .put("owner", "android").put("created",System.currentTimeMillis()).put("auto", auto && fingerprint.first <= DEVICE_AUTO_MAX).put("ready", true)
                .put("room", room.takeIf { syncId.matches(it) }).put("mode", normalizeMode(mode)))
            saveFiles(settings, rows)
        } catch (error: Exception) {
            temp.delete()
            real.delete()
            throw error
        }
    }
    suspend fun removeFileCard(settings: DeviceSyncSettings, id: String) = withContext(Dispatchers.IO) {
        val rows = fileRows(settings)
        val card = rows.firstOrNull { it.optString("id")==id } ?: return@withContext
        card.put("removed",true)
        if(card.optString("room")==TRANSFER_ID)card.put("removePending",true)
        listOf("wanted","instruction").forEach(card::remove)
        if(card.optString("owner")!="android")card.remove("demand")
        saveFiles(settings,rows)
    }
    suspend fun request(settings: DeviceSyncSettings, id: String) = withContext(Dispatchers.IO) {
        val rows = fileRows(settings)
        val card = rows.firstOrNull { it.optString("id") == id && it.optString("owner") == "desktop" } ?: error("文件卡片未找到")
        val remaining = card.getLong("size") - filePath(id, true).length()
        require(filePath(id).parentFile!!.usableSpace > remaining + 2 * DEVICE_BLOCK) { "手机剩余空间不足以保存原件" }
        if (card.optString("wanted").isBlank() || card.optBoolean("paused")) setDeviceDownloadPaused(card, false)
        saveFiles(settings, rows)
    }
    suspend fun pauseDownload(settings: DeviceSyncSettings, id: String) = withContext(Dispatchers.IO) {
        val rows = fileRows(settings)
        val row = rows.firstOrNull { it.optString("id") == id } ?: error("文件卡片未找到")
        if (!filePath(id).isFile) setDeviceDownloadPaused(row, true)
        saveFiles(settings, rows)
    }
    suspend fun exportFile(id: String, uri: Uri) = withContext(Dispatchers.IO) {
        val path = filePath(id)
        require(path.isFile) { "原件还未下载" }
        context.contentResolver.openOutputStream(uri, "wt")?.use { out -> path.inputStream().use { it.copyTo(out, 65536) } }
            ?: error("无法保存文件")
    }
    private fun prepareStagePacks(settings:DeviceSyncSettings,scope:SyncScope,files:MutableList<JSONObject>,pair:String,run:JSONObject?):Boolean {
        if(!settings.stageAllowed(false)&&!settings.stageAllowed(true))return false
        val catalog=StageLibrary.packs(context)
        if(run!=null&&!run.has("catalog")){
            run.put("catalog",JSONArray(catalog.filter{it.folder!=null}.map{it.id+"/"+it.edition}))
            if(packRun(pair)?.optString("id")==run.optString("id"))saveRun(pair,run)
        }
        val selected=run?.optJSONArray("catalog")?.strings()?.toSet().orEmpty()
        val attempt=run?.optString("id").orEmpty()
        var changed=false
        val routes=(if(settings.stageAllowed(false))1 else 0) or (if(settings.stageAllowed(true))2 else 0)
        for(row in files){
            val pack=row.optString("stagePack")
            if(pack.isNotEmpty()&&row.optString("owner")=="android"&&pack+"/"+row.optInt("edition") in selected&&(row.optInt("stageRoutes")!=routes||row.optString("stageAttempt")!=attempt)){
                row.put("stageRoutes",routes).put("stageAttempt",attempt).put("published",false);changed=true
            }
            if(pack.isEmpty()||scope.source=="phone"||row.optString("owner")!="desktop"||row.optBoolean("removed"))continue
            if(row.optBoolean("stageInstalled")&&row.optString("stageAttempt")==attempt)continue
            row.put("stageAttempt",attempt).put("stageInstalled",false)
            val edition=row.getInt("edition")
            if(catalog.any{it.id==pack&&it.edition>=edition}){
                row.put("stageInstalled",true);row.remove("wanted");changed=true;continue
            }
            if(row.optBoolean("paused")||row.optLong("stageRetry")>System.currentTimeMillis()||row.optInt("stageRoutes") and routes==0)continue
            val file=filePath(row.getString("id"))
            try{
                if(file.isFile){
                    val preview=StageLibrary.inspect(context,Uri.fromFile(file))
                    try{
                        require(preview.id==pack&&preview.edition==edition){"素材包内容与同步清单不符"}
                        StageLibrary.installIfNewer(context,preview)
                    }finally{preview.folder?.deleteRecursively()}
                    row.put("stageInstalled",true)
                }else if(row.optString("wanted").isBlank()){
                    require(file.parentFile!!.usableSpace>=row.getLong("size")-filePath(row.getString("id"),true).length()+2*DEVICE_BLOCK){"存储空间不足"}
                    row.put("wanted",java.util.UUID.randomUUID().toString())
                }else continue
                row.remove("stageIssue")
            }catch(e:Exception){row.put("stageIssue",e.message.orEmpty()).put("stageRetry",System.currentTimeMillis()+60000)}
            changed=true
        }
        val pack=catalog.firstOrNull{p->p.folder!=null && p.id+"/"+p.edition in selected && files.none{it.optString("stagePack")==p.id&&it.optInt("edition")==p.edition&&(it.optString("owner")=="android"||it.optBoolean("stageInstalled"))}}
        if(scope.source!="desktop"&&pack!=null&&files.count{!it.optBoolean("removed")}<1000){
            val id=java.util.UUID.randomUUID().toString()
            val tmp=filePath(id,true)
            try{
                val dir=requireNotNull(pack.folder)
                val digest=MessageDigest.getInstance("SHA-256")
                java.util.zip.ZipOutputStream(java.security.DigestOutputStream(tmp.outputStream().buffered(),digest)).use{zip->
                    zip.setLevel(0)
                    for(item in dir.walkTopDown().filter{it.isFile}){
                        zip.putNextEntry(java.util.zip.ZipEntry(item.relativeTo(dir).invariantSeparatorsPath))
                        item.inputStream().buffered().use{it.copyTo(zip)};zip.closeEntry()
                    }
                }
                val size=tmp.length()
                check(tmp.renameTo(filePath(id))){"无法保存素材包传输缓存"}
                files.add(JSONObject().put("id",id).put("name",pack.title.take(230)+".zip").put("size",size).put("digest",digest.digest().hex())
                    .put("stagePack",pack.id).put("stageAttempt",attempt).put("edition",pack.edition).put("stageRoutes",routes).put("owner","android").put("auto",false).put("ready",true).put("created",System.currentTimeMillis()))
                changed=true
            }finally{tmp.delete()}
        }
        return changed
    }
    private fun nextFile(rows: List<JSONObject>): JSONObject? {
        val removed = rows.firstOrNull { it.optBoolean("removed") && it.optBoolean("removePending") && it.optString("room") == TRANSFER_ID }
        if (removed != null) return JSONObject().put("type", "remove").put("id", removed.getString("id"))
        val card = rows.firstOrNull { !it.optBoolean("removed") && it.optString("owner") == "android" && !it.optBoolean("published") }
        if (card != null) return JSONObject().put("type", "card").put("card", card.copyFields("id", "name", "size", "digest", "owner", "auto", "room", "mode", "reissue", "created","messageId","artifact","actorName","actorId","stagePack","edition","stageRoutes"))
        for (selected in deviceTransferOrder(rows)) {
        selected.put("servedAt", System.currentTimeMillis())
        val upload = selected.takeIf { it.optString("owner") == "android" }
        if (upload != null) {
            val demand = upload.getJSONObject("demand")
            val id = upload.getString("id")
            val offset = demand.getLong("offset")
            val file = filePath(id)
            require(file.isFile && file.length() == upload.getLong("size")) { "原件已不可用" }
            val size = minOf(file.length() - offset, DEVICE_BLOCK.toLong()).toInt()
            val bytes = ByteArray(size)
            java.io.RandomAccessFile(file, "r").use { stream -> stream.seek(offset); stream.readFully(bytes) }
            return JSONObject().put("type", "block").put("id", id).put("offset", offset).put("request", demand.getString("request"))
                .put("bytes", Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        val file = selected
            val id = file.getString("id")
            val request = file.optString("wanted")
            if (file.optString("owner") != "desktop" || request.isBlank() || filePath(id).isFile) continue
            val offset = filePath(id, true).length() / DEVICE_BLOCK * DEVICE_BLOCK
            return JSONObject().put("type", "want").put("id", id).put("offset", offset).put("request", request)
        }
        return null
    }
    private fun fileCardReview(card:JSONObject):JSONObject?{
        val r=card.optJSONObject("review")?:return null
        if(!syncId.matches(r.optString("id")) || r.optString("name").isBlank() || r.optString("text").isBlank())return null
        return JSONObject().put("id",r.getString("id")).put("name",r.getString("name").take(80)).put("text",r.getString("text").take(6000))
    }
    private fun receiveFile(packet: JSONObject, rows: MutableList<JSONObject>,cloud:Boolean) {
        val type = packet.getString("type")
        if (type == "remove") {
            val id = packet.getString("id")
            val card = rows.firstOrNull { it.optString("id") == id } ?: return
            if (card.optString("room") != TRANSFER_ID) return
            card.put("removed", true).remove("wanted"); card.remove("demand"); card.remove("removePending")
            filePath(id).delete(); filePath(id, true).delete()
            return
        }
        if (type == "card") {
            val card = packet.getJSONObject("card")
            val id = card.getString("id")
            val name = card.getString("name")
            val size = card.getLong("size")
            require(fileId.matches(id) && name.length in 1..255 && size in 0..DEVICE_FILE_MAX &&
                syncCode.matches(card.getString("digest")) && card.getString("owner") == "desktop") { "文件卡片无效" }
            if(card.has("stagePack"))require(Regex("[a-z0-9][a-z0-9_-]{0,59}").matches(card.getString("stagePack"))&&card.getInt("edition")>=1){"素材包标识无效"}
            val existing=rows.firstOrNull { it.optString("id")==id }
            if(existing?.optBoolean("removed")==true)return
            if(existing!=null){
                require(existing.optString("owner")=="desktop" && existing.optString("digest")==card.getString("digest")){"文件身份不匹配"}
                if(existing.has("stagePack")&&existing.optString("stagePack")==card.optString("stagePack"))existing.put("stageRoutes",card.optInt("stageRoutes") and 3)
                if(card.optLong("answerAt")>existing.optLong("answerAt") && card.optString("answer").isNotBlank()) {
                    existing.put("answer",card.getString("answer").take(16000)).put("answerAt",card.getLong("answerAt")).put("actorName",card.optString("actorName").take(80)).put("actorId",card.optString("actorId").take(80))
                    existing.put("review",fileCardReview(card))
                }
            }
            val offer=card.optString("reissue").takeIf { card.optBoolean("sendOriginal") && fileId.matches(it) }
            if(existing!=null && offer!=null && existing.optString("offer")!=offer &&
                existing.optString("owner")=="desktop" && existing.optString("digest")==card.getString("digest") &&
                !filePath(id).isFile && filePath(id).parentFile!!.usableSpace >= size+2*DEVICE_BLOCK){
                existing.put("offer",offer).put("auto",true).put("paused",false)
                if(existing.optString("wanted").isBlank())existing.put("wanted",java.util.UUID.randomUUID().toString())
            }
            if (existing==null) {
                require(rows.count { !it.optBoolean("removed") } < 1000) { "设备文件列表已满" }
                val stored = card.copyFields("id", "name", "size", "digest", "owner", "auto","hasCaption","artifact","stagePack","edition","stageRoutes")
                    .put("actorName",card.optString("actorName").take(80)).put("actorId",card.optString("actorId").take(80))
                card.optString("room").takeIf(syncId::matches)?.let { stored.put("room", it).put("mode", normalizeMode(card.optString("mode"))) }
                card.optString("instruction").take(8000).takeIf { it.isNotBlank() }?.let { stored.put("instruction",it) }
                card.optString("batchId").takeIf(fileId::matches)?.let{stored.put("batchId",it).put("batchIndex",card.optInt("batchIndex").coerceIn(0,11))}
                stored.put("review",fileCardReview(card))
                if(card.optString("answer").isNotBlank())stored.put("answer",card.getString("answer").take(16000)).put("answerAt",card.optLong("answerAt"))
                stored.put("created",card.optLong("created",System.currentTimeMillis()))
                if(offer!=null)stored.put("offer",offer)
                if (!card.has("stagePack") && card.optBoolean("auto") && (size <= DEVICE_AUTO_MAX || offer!=null) && filePath(id).parentFile!!.usableSpace >= size + 2 * DEVICE_BLOCK)
                    stored.put("wanted", java.util.UUID.randomUUID().toString())
                rows.add(stored)
            }
            return
        }
        val id = packet.getString("id")
        val request = packet.getString("request")
        val offset = packet.getLong("offset")
        val card = rows.firstOrNull { it.optString("id") == id } ?: error("等待文件卡片")
        if(card.optBoolean("removed") && (type!="want" || card.optString("owner")!="android"))return
        val size = card.getLong("size")
        require(fileId.matches(request) && offset in 0..size && offset % DEVICE_BLOCK == 0L) { "文件分块无效" }
        if (type == "want" && card.optString("owner") == "android") {
            val demand = card.optJSONObject("demand")
            if (demand == null || demand.optString("request") != request || demand.optLong("offset") <= offset)
                card.put("demand", JSONObject().put("offset", offset).put("request", request).put("cloud",cloud))
            return
        }
        require(type == "block" && card.optString("owner") == "desktop") { "文件分块不属于此设备" }
        if (card.optBoolean("paused") || card.optString("wanted") != request || filePath(id).isFile) return
        val part = filePath(id, true)
        val bytes = Base64.decode(packet.getString("bytes"), Base64.DEFAULT)
        require(bytes.size.toLong() == minOf(DEVICE_BLOCK.toLong(), size - offset)) { "文件块长度无效" }
        java.io.RandomAccessFile(part, "rw").use { stream ->
            val current = stream.length()
            require(current >= offset) { "等待较早的文件分块" }
            if (current in offset until offset + bytes.size) {
                stream.seek(offset)
                stream.write(bytes)
                stream.fd.sync()
            }
        }
        if (part.length() == size) {
            val actual = part.inputStream().use { fingerprint(it).second }
            if (actual != card.getString("digest")) {
                part.delete()
                card.put("wanted", java.util.UUID.randomUUID().toString())
                error("文件完整校验失败，准备重新下载")
            }
            check(part.renameTo(filePath(id))) { "无法完成文件保存" }
            card.remove("wanted")
        }
    }
    suspend fun save(settings: DeviceSyncSettings) = withContext(Dispatchers.IO) {
        if (settings.tier > 1) {
            deviceKeys(settings.code)
            require(settings.tier != 2 || settings.desktop.isNotBlank() || settings.panAddress.isNotBlank()) { "请填写 Windows 显示的电脑局域网地址。" }
            if (settings.panAddress.isNotBlank()) deviceLanAddress(settings.panAddress)
            if (settings.desktop.isNotBlank()) deviceLanAddress(settings.desktop)
        }
        if(settings.tier==3&&settings.relayOnly)require(settings.server.isNotBlank()&&settings.token.isNotBlank()){"仅服务器策略需要服务器地址和令牌。"}
        if (settings.tier == 3 && settings.server.isNotBlank()) deviceSyncUrl(settings.server)
        require(settings.token.length <= 512 && settings.token.none(Char::isISOControl)) { "服务器令牌格式无效" }
        if(settings.code.isNotBlank()){
            val unpaired=DeviceSyncSettings()
            val queued=fileRows(unpaired).filter{!it.optBoolean("removed")&&it.optString("room")==TRANSFER_ID}
            if(queued.isNotEmpty()){
                val catalog=fileRows(settings)
                val known=catalog.mapTo(mutableSetOf()){it.getString("id")}
                catalog+=queued.filter{known.add(it.getString("id"))}
                saveFiles(settings,catalog)
                saveFiles(unpaired,emptyList())
            }
        }
        settingsFile.writeJson(settings.json())
        check(context.getSharedPreferences("device-tier-v1", Context.MODE_PRIVATE).edit().putInt("tier", settings.tier).commit()) { "无法保存功能档位" }
    }

    suspend fun requeue(settings: DeviceSyncSettings) = withContext(Dispatchers.IO) {
        val file = atomic("ledger-${deviceKeys(settings.code).pair}.json")
        val ledger = read(file)
        val signatures = ledger.optJSONObject("signatures") ?: JSONObject()
        signatures.keys().asSequence().toList().forEach { id ->
            if (signatures.optString(id).isNotEmpty()) signatures.remove(id)
        }
        write(file, ledger.put("signatures", signatures))
        val rows = fileRows(settings)
        for (row in rows) if (row.optString("owner") == "android") {
            row.remove("published")
            row.put("reissue", java.util.UUID.randomUUID().toString())
        }
        saveFiles(settings, rows)
    }

    suspend fun export(uri: Uri, data: DeviceRows, world: String?) = withContext(Dispatchers.IO) {
        val at = System.currentTimeMillis()
        val payload = JSONObject().put("format", "kivotos-device-data").put("version", 1)
            .put("events", JSONArray(deviceExportRows(data, world).map { row -> SyncEvent(row.key, at, "android", row.value).json() }))
        val bytes = payload.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= SWAP_LIMIT) { "交换包超过 64 MiB" }
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("无法写入交换包")
    }
    suspend fun import(uri: Uri): List<SyncEvent> = withContext(Dispatchers.IO) {
        val raw = context.contentResolver.openInputStream(uri)?.use { readBounded(it, SWAP_LIMIT) } ?: error("无法读取交换包")
        val json = JSONObject(raw.toString(Charsets.UTF_8))
        require(json.optString("format") == "kivotos-device-data" && json.optInt("version") == 1) { "请选择双端交换包" }
        events(json.getJSONArray("events"))
    }

    suspend fun askWifiAssistant(settings:DeviceSyncSettings,query:JSONObject):JSONObject=withContext(Dispatchers.IO){
        require(settings.tier>=2 && !settings.paused && settings.desktop.isNotBlank()){"请先在设备同步中连接电脑并继续同步。"}
        require(deviceLanAllowed(context)){"请允许局域网访问。"}
        val keys=deviceKeys(settings.code)
        val result=lanExchange(context,settings.desktop,keys,JSONObject().put("pair",keys.pair).put("side","android").put("assistant",query))
        require(!result.has("issue")){result.optString("issue")}
        result.optJSONObject("assistant") ?: error("请更新桌面客户端并开启 Wi-Fi 文件助手。")
    }

    var peerProgress:Pair<Int,Int>?=null
        private set
    var addonStart=""
    private var addonDone=""
    var addonNotice=""; private set
    internal fun resetAddonSession(){addonDone="";addonNotice=""}
    internal data class NegotiatedScope(val scope: SyncScope, val peers: List<Pair<String, String>>, val supported: Boolean, val lanProblem: String,val addonSession:String="")
    suspend fun inspectScope(settings:DeviceSyncSettings,rooms:List<Conversation>) =
        negotiate(settings,deviceKeys(settings.code),deviceLanAllowed(context),rooms)
    private val fileSession=java.util.UUID.randomUUID().toString()
    private suspend fun negotiate(settings:DeviceSyncSettings,keys:DeviceKeys,localNetwork:Boolean,rooms:List<Conversation>):NegotiatedScope = withContext(Dispatchers.IO) {
        val file=atomic("scope-"+keys.pair+".json")
        val prior=read(file)
        var scope=maxOf(settings.scope, SyncScope.read(prior.optJSONObject("scope")),compareBy { it.rev })
        var peers=prior.optJSONArray("catalog") ?: JSONArray()
        val catalog=JSONArray(rooms.take(4096).map{JSONObject().put("id",it.id).put("name",(it.name+(if(it.temporary)" · 临时" else "")+" · "+it.worldline.name).take(80))})
        fun consume(v:JSONObject){scope=maxOf(scope,SyncScope.read(v.optJSONObject("scope")),compareBy{it.rev});v.optJSONArray("catalog")?.let{peers=it}}
        fun base()=JSONObject().put("pair",keys.pair).put("side","android").put("put",JSONArray()).put("check",JSONArray()).put("ack",JSONArray())
        var addonSession=""
        var supported=false
        var issue=""
        if(localNetwork&&!(settings.tier==3&&settings.relayOnly)) for((address,pan) in listOf(settings.desktop to false,settings.panAddress to true)){
            if(address.isBlank())continue
            val known=fileRows(settings).filter{it.optString("owner")=="desktop"}.map{it.getString("id")}
            val hello=base().put("scopeHello",true).put("scope",scope.json()).put("catalog",catalog)
            if(!pan && !settings.relayOnly && (ChatRuntime.peek()?.foreground==true))hello.put("addonStart",addonStart).put("addonDone",addonDone)
            if(known.size<=4096)hello.put("fileInventory",JSONObject().put("session",fileSession).put("ids",JSONArray(known)))
            val reply=try{lanExchange(context,address,keys,hello,pan)}catch(e:Exception){
                if(e is kotlinx.coroutines.CancellationException)throw e
                issue = if (e is java.io.IOException) deviceLanProblem(e) else deviceSyncProblem(e)
                null
            }
            if(reply?.optInt("scopeVersion")==1){consume(reply);supported=true;if(!pan){addonSession=reply.optString("addonSession");if(addonDone.isNotEmpty()&&reply.optString("addonCompleted")==addonDone){addonNotice="Wi-Fi 插件同步完成，双端均已确认";addonDone=""};if(addonSession.isNotEmpty())addonNotice="正在通过 Wi-Fi 交换插件" else if(addonDone.isEmpty()&&addonNotice=="正在通过 Wi-Fi 交换插件")addonNotice="";addonStart=""};break}
        }
        if(settings.tier==3 && settings.server.isNotBlank() && settings.token.isNotBlank()){
            val info=JSONObject().put("scope",scope.json()).put("catalog",catalog)
            val id=sha("scope:"+(System.currentTimeMillis()/60000)+":"+info).hex()
            val request=base().put("scopeMailbox",true).put("put",JSONArray().put(seal(keys,id,info)))
            val reply=try{cloudExchange(settings,request)}catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e;null}
            val packets=reply?.optJSONArray("received")?.objects().orEmpty()
            if(packets.isNotEmpty()){
                packets.forEach{consume(JSONObject(decryptDevicePacket(keys,it)))}
                write(file,JSONObject().put("scope",scope.json()).put("catalog",peers))
                try{cloudExchange(settings,base().put("scopeMailbox",true).put("ack",JSONArray(packets.map{it.getString("id")})))}catch(e:Exception){if(e is kotlinx.coroutines.CancellationException)throw e}
            }
        }
        val result=JSONObject().put("scope",scope.json()).put("catalog",peers)
        if(prior.toString()!=result.toString())write(file,result)
        NegotiatedScope(scope,peers.objects().map{it.getString("id") to it.getString("name")},supported,issue,addonSession)
    }

    suspend fun run(settings: DeviceSyncSettings, localNetwork: Boolean, current: () -> DeviceRows,
        commit: suspend (List<SyncEvent>, JSONObject, Set<String>) -> DeviceRows, active: () -> Boolean) =
        run(settings,localNetwork,current,commit,{_,_,_,_,_->},active=active)

    suspend fun run(settings: DeviceSyncSettings, localNetwork: Boolean, current: () -> DeviceRows,
        commit: suspend (List<SyncEvent>, JSONObject, Set<String>) -> DeviceRows, view:(SyncScope,List<Pair<String,String>>,Int,Int,Boolean)->Unit, refreshMedia:suspend (SyncScope)->Unit = {}, active: () -> Boolean) =
        run(settings,localNetwork,current,commit,view,refreshMedia,{true},active)

    suspend fun run(settings: DeviceSyncSettings, localNetwork: Boolean, current: () -> DeviceRows,
        commit: suspend (List<SyncEvent>, JSONObject, Set<String>) -> DeviceRows, view:(SyncScope,List<Pair<String,String>>,Int,Int,Boolean)->Unit, refreshMedia:suspend (SyncScope)->Unit, mayReceive:()->Boolean, active: () -> Boolean): DeviceSyncReport {
        if (settings.tier < 2 || settings.code.isBlank() || settings.paused) return DeviceSyncReport(route = "paused")
        val keys = deviceKeys(settings.code)
        val run=packRun(keys.pair)
        val onlyRelay=settings.tier==3&&settings.relayOnly
        val settings=settings.copy(stageWifi=run!=null&&!run.optBoolean("cloud")&&!onlyRelay,stageServer=run?.optBoolean("cloud")==true)
        var agreement=negotiate(settings,keys,localNetwork,current().room)
        val manual=agreement.addonSession.isNotEmpty() && (ChatRuntime.peek()?.foreground==true) && !onlyRelay
        val file = atomic((if(manual)"addons-" else "ledger-")+"${keys.pair}.json")
        val previous = withContext(Dispatchers.IO) { read(file) }
        val plan=agreement.scope
        val known=previous.optJSONObject("targetHashes")
        if(!manual && mayReceive() && plan.source=="desktop" && plan.rev==previous.optString("revision") && known!=null && active()){
            refreshMedia(plan.copy(source="merge",phone=plan.desktop))
            val snapshot=current()
            val changed=withContext(Dispatchers.Default){
                val target=scopedRows(snapshot,plan,"desktop").associateBy{it.key}
                known.keys().asSequence().any{k->(target[k]?.value?.let{sha(it.toString()).hex()}?:"")!=known.optString(k)} ||
                    plan.mirror && previous.optString("completedMirror").isNotEmpty() && target.keys.any{k->mirrorRecord(k)&&previous.optJSONObject("inventory")?.has(k)!=true}
            }
            if(changed && active()){
                val rev=maxOf(System.currentTimeMillis(),(plan.rev.take(13).toLongOrNull()?:0)+1).toString()+"-"+java.util.UUID.randomUUID()
                agreement=negotiate(settings.copy(scope=plan.copy(rev=rev)),keys,localNetwork,snapshot.room)
            }
        }
        val (rawScope,peers,supported,scopeIssue)=agreement
        fun mask(s:SyncSelection)=if(manual)SyncSelection(setOf("addons"),null) else s.copy(groups=s.groups-"addons")
        val scope=rawScope.copy(source=if(manual)"merge" else rawScope.source,phone=mask(rawScope.phone),desktop=mask(rawScope.desktop))
        fun addonSelected(s:SyncSelection)=s.roles==null && "addons" in s.groups
        val publishAddons=scope.source!="desktop" && addonSelected(scope.phone)
        val addonPrepared=(ChatRuntime.peek()?.foreground==true) && mayReceive() && (addonSelected(scope.phone)||addonSelected(scope.desktop))
        if(addonPrepared)ExtensionTransfer.reconcile(context,publishAddons,active)
        var addonReceived=false
        if(!active())return DeviceSyncReport(route="paused")
        if(!manual && mayReceive())refreshMedia(scope)
        if(!active())return DeviceSyncReport(route="paused")
        val ledger = previous.takeIf{it.optString("revision")==scope.rev} ?: JSONObject()
        val carry=if(ledger!==previous && scope.source=="merge")previous else null
        val lanes=ledger.optJSONObject("lanes")?:JSONObject()
        val targetHashes=ledger.optJSONObject("targetHashes")?:JSONObject()
        val bios=(if(scope.source=="merge")previous else ledger).optJSONObject("bios")?:JSONObject()
        val inventory=ledger.optJSONObject("inventory")?:JSONObject()
        var completedMirror=ledger.optString("completedMirror")
        var sentMirror=ledger.optString("sentMirror")
        fun manifest(keys:List<String>)=sha(keys.sorted().joinToString("\n")).hex()
        var clock = previous.optLong("lastClock")
        val signatures = ledger.optJSONObject("signatures") ?: JSONObject()
        val pending = ledger.optJSONObject("pending") ?: JSONObject()
        val seen = ledger.optJSONObject("seen") ?: JSONObject()
        val worlds = ledger.optJSONObject("worlds") ?: JSONObject()
        val chatRooms=current().room
        var stageProblem=""
        val files = if(manual)mutableListOf() else withContext(Dispatchers.IO) { fileRows(settings).also{
            val packs=try{prepareStagePacks(settings,scope,it,keys.pair,run)}catch(e:java.util.concurrent.CancellationException){throw e}catch(e:Exception){stageProblem="演出素材包 · "+e.message.orEmpty();true}
            val archived=appendSavedDeliveries(it,chatRooms,scope,settings)
            if(appendChatFiles(it,chatRooms,scope,settings.autoFiles)||archived||packs)saveFiles(settings,it)
        }}
        suspend fun saveFileLedger() = withContext(Dispatchers.IO) { saveFiles(settings, files) }
        suspend fun saveLedger() = withContext(Dispatchers.IO) {
            write(file, JSONObject().put("remaining",pending.length()).put("total",ledger.optInt("total")).put("inventory",inventory).put("completedMirror",completedMirror).put("sentMirror",sentMirror).put("lanes",lanes).put("revision",scope.rev).put("lastClock", clock).put("bios",bios).put("targetHashes",targetHashes).put("signatures", signatures).put("pending", pending).put("seen", seen).put("worlds", worlds))
        }
        fun isNewer(event: SyncEvent, old: JSONObject?) = old == null || event.at > old.optLong("at") ||
            event.at == old.optLong("at") && event.side > old.optString("side")
        fun mark(event: SyncEvent) = JSONObject().put("at", event.at).put("side", event.side)
        var preparedSnapshot:DeviceRows?=null
        var ledgerDirty = ledger!==previous
        suspend fun prepare(snapshot: DeviceRows) {
            if(preparedSnapshot?.hasSameSource(snapshot)==true)return
            preparedSnapshot=snapshot
            val local = withContext(Dispatchers.Default) {
                scopedRows(snapshot,scope,"phone").associate {
                    if(it.key.startsWith("room/") && "story" !in scope.phone.groups)it.value?.remove("stageRoute")
                    if(it.key.startsWith("message/"))lanes.put(it.key,it.value?.optString("mode"))
                    if(it.key.startsWith("media/") && it.value!=null)lanes.put(it.key,it.value.optString("slot")+"/"+it.value.optString("owner"))
                    it.key to Pair(it.value,sha(it.value.toString()).hex())
                }
            }
            fun add(key: String, value: JSONObject?, digest: String) {
                ledgerDirty=true
                clock = maxOf(System.currentTimeMillis(), clock + 1)
                val stamp=if(carry?.optJSONObject("signatures")?.optString(key)==digest)carry.optJSONObject("seen")?.optJSONObject(key) else null
                if(key.startsWith("room/") && value?.opt("bio") is String){
                    val text=value.getString("bio");val prior=bios.optJSONObject(key)
                    if(prior==null||prior.optString("text")!=text)bios.put(key,JSONObject().put("at",if(text.isNotEmpty()||prior!=null)clock else 0L).put("side","android").put("text",text))
                    value.put("bioStamp",bios.getJSONObject(key).copyFields("at","side"))
                }
                val event = SyncEvent(key, stamp?.optLong("at")?:clock,stamp?.optString("side")?:"android", value)
                seen.put(key, mark(event)); pending.put(key, event.json()); signatures.put(key, digest)
            }
            local.forEach { (key, row) ->
                if (key == "world/base" && snapshot.room.none { it.worldline.id == BASE_WORLDLINE }) return@forEach
                if ((signatures.optString(key) != row.second || key.startsWith("room/") && row.first?.opt("bio") is String && !bios.has(key)) && row.first.toString().toByteArray().size <= 690000)
                    add(key, row.first, row.second)
            }
            signatures.keys().asSequence().toList().forEach { key ->
                if(!scope.permits("phone",key,null,lanes.optString(key)))return@forEach
                if(key.startsWith("addon/") && key !in local && signatures.optString(key).isNotEmpty())add(key,null,"")
                val kind = key.substringBefore('/')
                if(kind in contextKinds && key !in local && signatures.optString(key).isNotEmpty() && (if(kind in setOf("wref","wlore","study","media"))"world/" else "room/")+key.split('/')[1] in local)add(key,null,"")
                if (key !in local && signatures.optString(key).isNotEmpty() && kind in socialKinds && "world/${key.split('/')[1]}" in local) add(key,null,"")
                if (key !in local && signatures.optString(key).isNotEmpty() && kind in setOf("message", "memory", "relationship") &&
                    (kind == "relationship" || "room/${key.split('/')[1]}" in local)) add(key, null, "")
            }
        }
        prepare(current()); if(ledgerDirty)saveLedger()

        val initial=pending.length()
        val maxPending=if(initial>0 && ledger.optInt("remaining")==0)initial else maxOf(initial,ledger.optInt("total"))
        ledger.put("total",maxPending)
        view(scope,peers,initial,initial,false)
        var lanProblem = ""
        var relayProblem = ""
        suspend fun exchange(cloud: Boolean, push: Boolean, pan: Boolean = false): Boolean {
            if (!active()) return false
            if(!cloud && scope.rev.isNotEmpty()&&!supported){lanProblem=scopeIssue.ifEmpty { "未收到同步范围回执，请确认两端已更新并联网" };return false}
            val page = JSONArray()
            var pageBytes=2
            val batch = mutableListOf<JSONObject>()
            if (push) for (row in pending.keys().asSequence().map(pending::getJSONObject)
                .sortedWith(compareBy<JSONObject> { syncOrder(it.getString("key")) }.thenBy { it.getLong("at") })) {
                if(row.getString("key").startsWith("addon/")!=(manual&&!cloud&&!pan))continue
                val bytes=row.toString().toByteArray().size + 1
                if (batch.size >= (if(cloud||pan)192 else 384) || (pageBytes + bytes > (if(cloud||pan)300000 else 630000) && batch.isNotEmpty())) break
                pageBytes+=bytes
                batch.add(row); page.put(row)
            }
            val list = JSONArray(batch.map { JSONArray().put(it.getString("key")).put(it.getLong("at")).put(it.getString("side")) })
            val id = sha(list.toString()).hex()
            val receiptKey=keys.pair+scope.rev+id+settings.desktop
            val queued=!cloud&&!pan&&acceptedLanBatch==receiptKey&&android.os.SystemClock.elapsedRealtime()<acceptedUntil
            val sealed = if (batch.isEmpty()||queued) null else withContext(Dispatchers.Default){seal(keys, id, page)}
            val file = if(manual)null else withContext(Dispatchers.IO){nextFile(files.filter{row->
                val side=if(row.optString("owner")=="android")"phone" else "desktop"
                val demand=row.optJSONObject("demand")
                if(row.optBoolean("removed")&&row.optBoolean("removePending")&&row.optString("room")==TRANSFER_ID)push
                else if(row.optBoolean("removed")&&(side!="phone"||demand==null))false
                else if(!row.has("stagePack"))push&&scope.allowsFile(side,row.optString("room"))
                else {
                    val routes=row.optInt("stageRoutes")
                    (side!="phone"||row.optString("stageAttempt")==run?.optString("id"))&&!pan&&settings.stageAllowed(cloud)&&routes and (if(cloud)2 else 1)!=0&&(scope.source=="merge"||scope.source==side)&&
                        (if(demand!=null)demand.optBoolean("cloud")==cloud else push||cloud&&(routes and 1==0||!settings.stageWifi))
                }
            })}
            if (file != null) saveFileLedger()
            val filePacketId = file?.let { sha(it.toString()).hex() }
            val filePacket = if (file != null && filePacketId != null) seal(keys, filePacketId, file, true) else null
            val controlId=if(!manual && !pan && run?.optBoolean("notify")==true&&run.optBoolean("cloud")==cloud)sha("stage:"+run.getString("id")).hex() else ""
            var mirrorId=""
            suspend fun request(ack: List<String>): JSONObject? {
                val send = JSONArray()
                if (ack.isEmpty()) {
                    if (sealed != null) send.put(sealed)
                    if(controlId.isNotEmpty()&&run!=null)send.put(seal(keys,controlId,run.copyFields("type","id","at","cloud"),true))
                    if(push && batch.isEmpty() && scope.mirror && scope.source=="phone"){
                        val ids=signatures.keys().asSequence().filter{mirrorRecord(it)&&signatures.optString(it).isNotEmpty()}.toList()
                        val digest=manifest(ids)
                        mirrorId=sha("mirror:"+scope.rev+":"+digest).hex()
                        if(mirrorId!=sentMirror)send.put(seal(keys,mirrorId,JSONObject().put("type","mirrorEnd").put("revision",scope.rev).put("count",ids.size).put("digest",digest),true))
                    }
                    if (filePacket != null && (sealed == null || sealed.getString("data").length + filePacket.getString("data").length <= 980000))
                        send.put(filePacket)
                }
                val check = JSONArray()
                if(controlId.isNotEmpty())check.put(controlId)
                if (batch.isNotEmpty()) check.put(id)
                if (filePacketId != null) check.put(filePacketId)
                if(mirrorId.isNotEmpty() && mirrorId!=sentMirror) check.put(mirrorId)
                val data = JSONObject().put("pair", keys.pair).put("side", "android").put("scopeRev",scope.rev).put("total",maxPending).put("remaining",pending.length())
                    .put("put", send).put("check", check).put("ack", JSONArray(ack)).apply{if(manual)put("addonSession",agreement.addonSession)}
                return try {
                    withContext(Dispatchers.IO) {
                        if (cloud) cloudExchange(settings, data)
                        else lanExchange(context, if (pan) settings.panAddress else settings.desktop, keys, data, pan)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) {
                    if (cloud) relayProblem = "服务器 · " + deviceSyncProblem(e)
                    else {
                        val detail = if (e is java.io.IOException) deviceLanProblem(e) else deviceSyncProblem(e)
                        lanProblem = if (pan) listOf(lanProblem, "蓝牙 PAN · $detail").filter(String::isNotEmpty).joinToString("；") else detail
                    }
                    null
                }
            }
            val result = request(emptyList()) ?: return false
            if(!cloud&&!pan&&result.optJSONArray("accepted")?.strings()?.contains(id)==true){
                acceptedLanBatch=receiptKey
                acceptedUntil=android.os.SystemClock.elapsedRealtime()+3500L
            }
            if(!cloud)peerProgress=result.optJSONObject("peerProgress")?.let{it.optInt("total") to it.optInt("remaining")}
            if((initial>0 || file!=null) && (!cloud || result.getJSONArray("done").length()>0))view(scope,peers,initial,pending.length(),true)
            if (!active()) return false
            val done = result.getJSONArray("done").strings()
            if(controlId.isNotEmpty()&&controlId in done){
                val latest=packRun(keys.pair)
                if(latest!=null&&latest.optString("id")==run?.optString("id"))saveRun(keys.pair,latest.put("notify",false))
            }
            if(mirrorId.isNotEmpty() && mirrorId in done){sentMirror=mirrorId;saveLedger()}
            if (id in done) {
                batch.forEach { row ->
                    val key = row.getString("key")
                    if (pending.optJSONObject(key)?.optLong("at") == row.optLong("at")) pending.remove(key)
                }
                saveLedger()
            }
            if (file != null && filePacketId in done) {
                if (file.optString("type") == "card") {
                    files.firstOrNull { it.optString("id") == file.getJSONObject("card").optString("id") }?.put("published", true)
                } else if (file.optString("type") == "remove") {
                    files.firstOrNull { it.optString("id") == file.optString("id") }?.remove("removePending")
                } else if (file.optString("type") == "block") {
                    val original = files.firstOrNull { it.optString("id") == file.optString("id") }
                    val demand = original?.optJSONObject("demand")
                    if (demand?.optString("request") == file.optString("request") && demand.optLong("offset") == file.optLong("offset")) {
                        original.put("sentBytes", minOf(original.getLong("size"), file.getLong("offset") + DEVICE_BLOCK))
                        original.remove("demand")
                    }
                }
                saveFileLedger()
            }
            val packets = result.getJSONArray("received").objects()
            if (packets.isNotEmpty() && mayReceive()) {
                view(scope,peers,initial,pending.length(),true)
                val textRows = packets.filterNot { it.optBoolean("file") }
                val ack = textRows.map { it.getString("id") }.toMutableList()
                val incoming = withContext(Dispatchers.Default) { textRows.flatMap { unseal(keys, it) } }
                if (!active()) return false
                if(incoming.isNotEmpty())prepare(current())
                val eligible=incoming.filter{it.key.startsWith("addon/")==(manual&&!cloud&&!pan) && scope.permits("desktop",it.key,it.value,lanes.optString(it.key))}
                val onlyBio=mutableListOf<SyncEvent>()
                for(event in eligible){
                    val v=event.value?:continue
                    if(!event.key.startsWith("room/")||v.optBoolean("dependencyOnly")||v.opt("bio") !is String)continue
                    val text=v.getString("bio").take(1200)
                    val stamp=v.optJSONObject("bioStamp")
                    val valid=stamp!=null && stamp.optLong("at",-1) in 0..System.currentTimeMillis()+86400000 && stamp.optString("side") in setOf("android","desktop")
                    val candidate=event.copy(at=if(valid)stamp!!.getLong("at") else if(text.isEmpty())0L else event.at,side=if(valid)stamp!!.getString("side") else event.side)
                    if(scope.source!="merge" || isNewer(candidate,bios.optJSONObject(event.key))){
                        bios.put(event.key,mark(candidate).put("text",text))
                        if(!isNewer(event,seen.optJSONObject(event.key)))onlyBio.add(event.copy(bioOnly=true))
                    }
                    val accepted=bios.getJSONObject(event.key)
                    v.put("bio",accepted.getString("text"))
                    pending.optJSONObject(event.key)?.optJSONObject("value")?.takeIf{!it.optBoolean("dependencyOnly")}?.apply{
                        put("bio",accepted.getString("text"));put("bioStamp",accepted.copyFields("at","side"))
                    }
                }
                val changes = eligible.filter { isNewer(it, seen.optJSONObject(it.key)) }.groupBy { it.key }
                    .values.mapNotNull { list -> list.maxWithOrNull(compareBy<SyncEvent> { it.at }.thenBy { it.side }) }
                if (changes.isNotEmpty() || onlyBio.isNotEmpty()) {
                    val deletedPosts = changes.mapNotNullTo(hashSetOf()) { change ->
                        val kind = change.key.substringBefore('/')
                        if (kind != "comment" && kind != "like") return@mapNotNullTo null
                        val parent = "post/" + change.key.substringAfter('/').substringBeforeLast('/')
                        parent.takeIf { signatures.has(it) && signatures.optString(it).isEmpty() }
                    }
                    val stored = commit(changes+onlyBio.map{it.copy(value=JSONObject().put("bio",bios.getJSONObject(it.key).getString("text")))}, worlds, deletedPosts)
                    if((ChatRuntime.peek()?.foreground==true) && changes.any{it.key.startsWith("addon/")}){addonReceived=true;ExtensionTransfer.reconcile(context,publishAddons,active)}
                    val projection = withContext(Dispatchers.Default) {
                        scopedRows(stored,scope,if(scope.source=="desktop")"desktop" else "phone").associate { it.key to sha(it.value.toString()).hex() }
                    }
                    changes.forEach { event ->
                        if(scope.mirror && scope.source=="desktop" && mirrorRecord(event.key)){
                            if(event.value!=null)inventory.put(event.key,true) else inventory.remove(event.key)
                        }
                        if(event.key.startsWith("message/") && event.value!=null)lanes.put(event.key,event.value.optString("mode"))
                        if(event.key.startsWith("media/") && event.value!=null)lanes.put(event.key,event.value.optString("slot")+"/"+event.value.optString("owner"))
                        clock = maxOf(clock, event.at)
                        seen.put(event.key, mark(event))
                        signatures.put(event.key, projection[event.key].orEmpty())
                        if(scope.source=="desktop" && (mirrorRecord(event.key)||event.key.startsWith("room/")))targetHashes.put(event.key,projection[event.key].orEmpty())
                        pending.remove(event.key)
                    }
                }
                saveLedger()
                var fileError: Exception? = null
                for (packet in packets.filter { it.optBoolean("file") }) {
                    if (!active()) break
                    if(manual){ack.add(packet.getString("id"));continue}
                    try {
                        val data=withContext(Dispatchers.Default){JSONObject(decryptDevicePacket(keys,packet))}
                        if(data.optString("type")=="stageRequest"){if(!pan)acceptPackRequest(keys.pair,data,cloud)}
                        else if(data.optString("type")=="mirrorEnd"){
                            if(scope.mirror && scope.source=="desktop" && data.optString("revision")==scope.rev && data.optString("digest")!=completedMirror){
                                val ids=inventory.keys().asSequence().toList()
                                if(ids.size==data.optInt("count",-1) && manifest(ids)==data.optString("digest")){
                                    val remove=scopedRows(current(),scope,"desktop").filter{mirrorRecord(it.key)&&!inventory.has(it.key)}.map{SyncEvent(it.key,System.currentTimeMillis(),"desktop",null)}
                                    if(!active())return false
                                    if(remove.isNotEmpty())commit(remove,worlds,remove.filter{it.key.startsWith("post/")}.map{it.key}.toSet())
                                    completedMirror=data.getString("digest");saveLedger()
                                } else error("正在核对来源清单，请稍后重试。")
                            }
                        }else withContext(Dispatchers.IO){
                            val card=data.optJSONObject("card") ?: files.find{it.optString("id")==data.optString("id")}
                            if(card!=null){
                                val side=if(card.optString("owner")=="android")"phone" else "desktop"
                                val allowed=if(data.optString("type")=="remove"&&card.optString("room")==TRANSFER_ID)true else if(card.has("stagePack"))(scope.source=="merge"||scope.source==side)&&(data.optString("type")=="card"||!pan&&settings.stageAllowed(cloud)) else scope.allowsFile(side,card.optString("room"))
                                if(allowed)receiveFile(data,files,cloud)
                            }
                        }
                        ack.add(packet.getString("id"))
                    } catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        fileError = error
                    }
                }
                if (!manual && packets.any { it.optBoolean("file") }) saveFileLedger()
                val ackFailed = active() && ack.isNotEmpty() && request(ack) == null
                fileError?.let { throw it }
                if (ackFailed) return false
            }
            return true
        }

        val tryWifi = settings.panAddress.isBlank() || localWifiNetwork(context) != null
        val local = !onlyRelay && localNetwork && settings.desktop.isNotBlank() && tryWifi && exchange(false, true)
        if(local && active() && pending.length() in 1 until initial){
            view(scope,peers,initial,pending.length(),true)
            exchange(false,true)
        }
        val pan = !manual && !onlyRelay && !local && localNetwork && settings.panAddress.isNotBlank() && active() && exchange(false, true, pan = true)
        val remote = !manual && settings.tier == 3 && settings.server.isNotBlank() && settings.token.isNotBlank() && exchange(true, !local && !pan)
        view(scope,peers,initial,pending.length(),(local||pan) && initial>0)
        if(manual && local && addonPrepared && !addonReceived && mayReceive() && pending.keys().asSequence().none{it.startsWith("addon/")})addonDone=agreement.addonSession
        return DeviceSyncReport(relay=remote,route = when { local -> "wifi"; pan -> "pan"; remote -> "server"; lanProblem.isNotEmpty() || relayProblem.isNotEmpty() -> "error"; else -> "waiting" },
            pending = pending.length(), bytes = pending.toString().toByteArray().size.toLong(),
            files = files.count { (it.optBoolean("removed") && it.optBoolean("removePending") && it.optString("room") == TRANSFER_ID) || (!it.optBoolean("removed") && (if(it.has("stagePack")) (scope.source=="merge"||scope.source==if(it.optString("owner")=="android")"phone" else "desktop")&&it.optInt("stageRoutes") and ((if(settings.stageAllowed(false))1 else 0) or (if(settings.stageAllowed(true))2 else 0))!=0 else scope.allowsFile(if(it.optString("owner")=="android") "phone" else "desktop",it.optString("room"))) && (it.optString("wanted").isNotBlank() || it.optJSONObject("demand") != null || it.optString("owner") == "android" && !it.optBoolean("published"))) },
            problem = when { local || pan -> listOf(relayProblem,stageProblem).filter(String::isNotBlank).joinToString(" · "); remote -> stageProblem; relayProblem.isNotEmpty() -> listOf(lanProblem,relayProblem).filter(String::isNotEmpty).joinToString(" · "); !localNetwork -> "允许局域网访问后可连接电脑"; settings.desktop.isBlank() && settings.panAddress.isBlank() -> "尚未填写电脑局域网地址"; else -> lanProblem })
    }
}

internal fun deviceTier(context: Context): Int = context.getSharedPreferences("device-tier-v1", Context.MODE_PRIVATE)
    .getInt("tier", if (listOf("cloud-config.enc", "ntfy-config.enc", "openclaw.enc", "openclaw-private-desktop.enc").any { File(context.noBackupFilesDir, it).isFile }) 3 else 1)
    .coerceIn(1, 3)
