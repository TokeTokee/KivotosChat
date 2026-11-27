package com.mrfeng.kivotoschat

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.json.JSONObject
import org.json.JSONArray

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class DeliveryRecipeReadinessTest {
    @Test fun chartSettingsCopyAcrossRolesWithoutOldContent(){val store=DeliveryRecipes(RuntimeEnvironment.getApplication());val original=DeliveryRecipe(name="带图周报",formats=setOf("word","xlsx","pptx"),totals=false,charts=true);store.save("source-role",original);val copy=store.copy("source-role","target-role",original.id);assertNotEquals(original.id,copy.id);assertEquals(original.formats,copy.formats);assertFalse(copy.totals);assertTrue(copy.charts);assertEquals(listOf(original),store.rows("source-role"));assertEquals(listOf(copy),store.rows("target-role"));assertFalse(deliveryRecipeJson(copy).has("text"));assertFalse(deliveryRecipeJson(copy).has("sourceHash"))}
    @Test fun oldRecipeWithoutChartFieldRemainsReadable(){val raw=JSONObject().put("id","old").put("name","旧周报").put("formats",JSONArray().put("word")).put("totals",false);val read=deliveryRecipeFromJson(raw);assertEquals(setOf("word"),read.formats);assertFalse(read.totals);assertTrue(read.charts)}
    @Test fun copyPreservesIndependentSettingsAfterSourceChange(){val store=DeliveryRecipes(RuntimeEnvironment.getApplication());val r=DeliveryRecipe(name="独立预设",formats=setOf("pptx"),charts=false);store.save("copy-source",r);val copied=store.copy("copy-source","copy-target",r.id);store.save("copy-source",r.copy(formats=setOf("word"),charts=true));assertEquals(copied,store.rows("copy-target").single());assertFalse(copied.charts)}
    @Test fun recipeSurvivesRestartAndDoesNotContainOldConversation(){val context=RuntimeEnvironment.getApplication();val store=DeliveryRecipes(context);val r=DeliveryRecipe(name="周报",formats=setOf("word","xlsx","pptx"),totals=false);store.save("recipe-role",r);assertEquals(r,DeliveryRecipes(context).rows("recipe-role").single());assertTrue(store.rows("other-role").isEmpty());assertFalse(deliveryRecipeJson(r).has("messages"));assertFalse(deliveryRecipeJson(r).has("token"))}
    @Test fun sameNameReplacesOptionsAndRemoveOnlyTouchesThatRole(){val context=RuntimeEnvironment.getApplication();val store=DeliveryRecipes(context);store.save("one",DeliveryRecipe(name="周报",formats=setOf("word")));val changed=DeliveryRecipe(name="周报",formats=setOf("pptx"));store.save("one",changed);store.save("two",changed);assertEquals(listOf(changed),store.rows("one"));store.remove("one",changed.id);assertTrue(store.rows("one").isEmpty());assertEquals(listOf(changed),store.rows("two"))}
    @Test fun explicitRecipeCommandRequiresName(){assertEquals("周报",deliveryRecipeCommand("用交付预设：周报"));assertEquals("周报",deliveryRecipeCommand("请使用交付预设: 周报。"));assertNull(deliveryRecipeCommand("用交付预设"));assertNull(deliveryRecipeCommand("如何使用交付预设：周报"))}
    @Test fun disconnectedAndConnectedButUnreadyHermesAreDifferent(){assertEquals("设备离线",hermesToolReadiness(JSONObject(),false).state);assertEquals("模型接口未就绪",hermesToolReadiness(JSONObject().put("connected",true).put("readyReason","authentication-refused"),false).state)}
    @Test fun nativePermissionIsNotInferredFromTextGatewayOnline(){val worker=JSONObject().put("connected",true).put("ready",true);assertEquals("检查通过",hermesToolReadiness(worker,false).state);assertEquals("原生目录未就绪",hermesToolReadiness(worker,true).state)}
    @Test fun currentNativeCatalogActuallyPermitsReadiness(){val worker=JSONObject().put("connected",true).put("ready",true).put("nativeCatalog",JSONObject().put("ready",true).put("checkedAt",System.currentTimeMillis()/1000));assertEquals("检查通过",hermesToolReadiness(worker,true).state)}
    @Test fun executionTargetAndWorkerOnlineDeterminePythonReadiness(){val workers=JSONArray().put(JSONObject().put("kind","host").put("enabled",true).put("online",true));assertEquals("主电脑执行器在线",pythonToolReadiness(workers,"auto",false).state);assertEquals("需要开启手机执行器",pythonToolReadiness(workers,"android",false).state);assertEquals("手机执行器运行中",pythonToolReadiness(workers,"android",true).state);assertEquals("手机后备运行中",pythonToolReadiness(JSONArray(),"auto",true).state);assertEquals("等待执行设备",pythonToolReadiness(JSONArray(),"auto",false).state)}
    @Test fun maintenanceDoesNotLookLikeExecutableOnline(){val workers=JSONArray().put(JSONObject().put("kind","host").put("enabled",true).put("online",true).put("draining",true));assertEquals("等待执行设备",pythonToolReadiness(workers,"auto",false).state);assertEquals("维护中",hermesToolReadiness(JSONObject().put("connected",true).put("maintenance",true),false).state)}
}
