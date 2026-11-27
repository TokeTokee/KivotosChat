package com.mrfeng.kivotoschat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WorldlineContinuityTest {
    private val line = Worldline("7511a96f-b12d-410d-bfa7-379b8a22abc8", "校园", strict = true)
    private val office = StoryPosition("办公室", "周一中午")
    private val restaurant = StoryPosition("餐厅")
    private val current = WorldlinePosition(office, "优香", 10)
    private val locations = listOf("办公室", "餐厅", "餐厅二楼")

    @Test fun legacyAndNewWorldlinesAreFlexibleUntilOptedIn() {
        assertFalse(worldlineFromJson(line.json().apply { remove("strict") }).strictEnabled)
        assertFalse(worldlineFromJson(JSONObject().put("id", BASE_WORLDLINE).put("strict", true)).strictEnabled)
        assertTrue(worldlineFromJson(line.json()).strictEnabled)
        val rows = listOf(Conversation(name = "爱丽丝", persona = "", worldline = line))
        assertFalse(prepareWorldlineBranch(line, "自由分支", rows, emptyList(), WorldlineInheritance()).worldline.strictEnabled)
        assertTrue(prepareWorldlineBranch(line, "严格分支", rows, emptyList(), WorldlineInheritance(strict = true)).worldline.strictEnabled)
    }

    @Test fun samePlaceAndHypotheticalSpeechDoNotConflict() {
        assertNull(worldlineSceneConflict(current, storyArrival("我在办公室整理文件。", locations)!!))
        assertNull(storyArrival("我们要不要去餐厅？", locations))
        assertNull(storyArrival("我如果在餐厅，你会来吗？", locations))
        assertNull(storyArrival("我在餐厅外面等着。", locations))
        assertNull(storyArrival("优香到了餐厅。", locations))
        assertNull(storyArrival("我现在在和她吃饭。", emptyList()))
        assertEquals(restaurant, storyArrival("我现在在餐厅和她吃饭。", emptyList())?.position)
        assertEquals(StoryPosition("港口办公室"), storyArrival("我已经到了港口办公室。", emptyList())?.position)
        assertEquals("餐厅二楼", storyArrival("我到了餐厅二楼。", locations)?.position?.location)
    }

    @Test fun explicitLocationConflictAndTransitions() {
        val arrival = storyArrival("我现在在餐厅吃饭。", locations)!!
        val conflict = worldlineSceneConflict(current, arrival)!!
        assertEquals(restaurant, arrival.position)
        assertEquals("我离开办公室，来到餐厅。", conflict.draftTransition)
        val transition = storyArrival("我离开办公室，来到了餐厅。", locations)!!
        assertTrue(transition.hasTransition)
        assertNull(worldlineSceneConflict(current, transition))
        assertNotNull(worldlineSceneConflict(current, storyArrival("地点：餐厅\n时间：晚上", locations)!!))
        assertNull(worldlineSceneConflict(current, storyArrival("次日，到了餐厅。", locations)!!))
        assertNull(worldlineSceneConflict(current, storyArrival("我离开办公室，来到了餐厅。", locations)!!))
        assertNotNull(worldlineSceneConflict(current, storyArrival("我离开操场，来到餐厅。", locations)!!))
        assertNotNull(worldlineSceneConflict(current, storyArrival("地点：天台\n时间：同一时段", locations)!!))
        assertEquals("周一中午", storyPositionAfter(current, storyArrival("地点：餐厅\n时间：同一时段", locations)!!).time)
    }

    @Test fun ordinaryNarrationSupportsCafesShopsAndNamedCompanions() {
        assertEquals("咖啡厅", storyArrival("我和爱丽丝来到了咖啡厅，先找了张桌子。", emptyList())?.position?.location)
        assertEquals("蛋糕店", storyArrival("来到蛋糕店。", emptyList())?.position?.location)
        assertEquals("银月回廊", storyArrival("我和爱丽丝在银月回廊等着。", emptyList())?.position?.location)
        assertNull(storyArrival("我准备去蛋糕店。", emptyList()))
        assertNull(storyArrival("爱丽丝到了蛋糕店。", emptyList()))
        assertNull(storyArrival("我们到了蛋糕店吗？", emptyList()))
        assertTrue(storyArrival("我从咖啡厅来到蛋糕店。", emptyList())!!.hasTransition)
        val cafe = WorldlinePosition(StoryPosition("咖啡厅"), "爱丽丝", 5)
        assertNotNull(worldlineSceneConflict(cafe, storyArrival("到蛋糕店了。", emptyList())!!))
    }

    @Test fun sharedPlayerPositionCarriesAcrossRoomsWithoutPrivateStoryContent() {
        val alice = Conversation(id = "alice", name = "隐私会话甲", persona = "", mode = "story", worldline = line,
            messages = listOf(ChatMessage(text = "私下见闻：交出了钥匙", mine = true, time = 20, mode = "story",
                confirmedStoryPosition = StoryPosition("咖啡厅"), storyRecord = StoryRecord("confirmed", "", "",
                    fact = "私下见闻：交出了钥匙", witnesses = setOf("alice")))))
        val other = Conversation(id = "other", name = "乙", persona = "", mode = "story", worldline = line)
        val reference = worldlineStoryReference(other, listOf(alice, other))
        assertTrue(reference.contains("咖啡厅"))
        assertFalse(reference.contains("交出了钥匙"))
        assertFalse(reference.contains(alice.name))
        assertEquals("", worldlineStoryReference(other.copy(worldline = line.copy(id = "foreign")), listOf(alice)))
    }

    @Test fun savedPositionUsesOnlyConfirmedEvidenceFromItsOwnLine() {
        val alice = Conversation(name = "爱丽丝", persona = "", mode = "story", worldline = line,
            scene = SceneState(location = "模型提出的其他地点"), confirmedScenePosition = office, sceneConfirmedAt = 10,
            messages = listOf(
                ChatMessage(text = "转场", mine = true, time = 11, confirmedStoryPosition = restaurant),
                ChatMessage(text = "已撤回", mine = true, time = 12, status = "withdrawn",
                    confirmedStoryPosition = StoryPosition("车站"))
            ))
        val unrelated = alice.copy(name = "另一分支", worldline = line.copy(id = "another"), sceneConfirmedAt = 100)
        val temporary = alice.copy(name = "临时对话", temporary = true, sceneConfirmedAt = 100)
        val roundTrip = conversationsFromJson(conversationsToJson(listOf(alice)))
        assertEquals(WorldlinePosition(restaurant, "爱丽丝", 11),
            savedWorldlinePosition(roundTrip + listOf(unrelated, temporary), line.id))
        assertEquals(office, savedWorldlinePosition(roundTrip, line.id, alice.messages.first().id)?.position)
        assertTrue(worldlineStoryReference(alice, listOf(alice)).contains("餐厅"))
        assertTrue(worldlineStoryReference(alice.copy(mode = "dialogue"), listOf(alice)).isEmpty())
        assertTrue(worldlineStoryReference(alice.copy(worldline = line.copy(strict = false)), listOf(alice)).isEmpty())
    }
}
