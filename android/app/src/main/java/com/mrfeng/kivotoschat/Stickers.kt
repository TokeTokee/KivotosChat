package com.mrfeng.kivotoschat
import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal const val STICKER_LIBRARY_LIMIT = 100
internal data class Sticker(val id: String, val label: String)
internal fun validStickerId(id: String) = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}").matches(id)
internal fun stickerFile(context: Context, id: String): File? = if (validStickerId(id)) File(context.filesDir, "stickers/$id.png") else null
internal class StickerStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("stickers", Context.MODE_PRIVATE)
    var aiEnabled: Boolean
        get() = prefs.getBoolean("ai", true)
        set(value) { prefs.edit().putBoolean("ai", value).apply() }
    fun list(): List<Sticker> {
        val rows = JSONArray(prefs.getString("items", "[]"))
        return (0 until rows.length()).map { rows.getJSONObject(it) }.map { Sticker(it.getString("id"), it.getString("label")) }
    }
    private fun save(items: List<Sticker>) { check(prefs.edit().putString("items", JSONArray(items.map { JSONObject().put("id", it.id).put("label", it.label) }).toString()).commit()) }
    fun mergeLibrary(items: List<Sticker>) {
        val library=list().associateByTo(linkedMapOf()){it.id}
        for(item in items)library[item.id]=item
        save(library.values.take(STICKER_LIBRARY_LIMIT))
    }
    fun hide(id: String) = hideMany(setOf(id))
    // Update the library in one commit; retain image files referenced by old messages.
    fun hideMany(ids: Set<String>) {
        if (ids.isEmpty()) return
        save(list().filterNot { it.id in ids })
    }
    suspend fun add(uri: Uri, label: String, register: Boolean = true): Sticker = withContext(Dispatchers.IO) {
        require(label.trim().length in 1..60) { "请填写1–60字的表情描述。" }
        require(!register || list().size < STICKER_LIBRARY_LIMIT) { "表情库最多 ${STICKER_LIBRARY_LIMIT} 张，请先移除不常用的表情。" }
        val bitmap=readPreparedImage(context,uri,512)
        addBitmap(bitmap,label,register)
    }
    suspend fun addBitmap(bitmap:Bitmap,label:String,register:Boolean=true):Sticker=withContext(Dispatchers.IO){
        require(label.trim().length in 1..60)
        require(!register || list().size < STICKER_LIBRARY_LIMIT) { "表情库最多 ${STICKER_LIBRARY_LIMIT} 张，请先移除不常用的表情。" }
        val item = Sticker(UUID.randomUUID().toString(), label.trim())
        val file = stickerFile(context, item.id)!!
        file.parentFile!!.mkdirs()
        try {
            file.writeBytes(compressedImageBytes(bitmap))
            if (register) save(list() + item)
        } catch (e: Exception) { file.delete(); throw e } finally { bitmap.recycle() }
        item
    }
}
@Composable
internal fun StickerImage(id: String, description: String) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, id) { value = withContext(Dispatchers.IO) { stickerFile(context, id)?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) } } }
    if (bitmap != null) Image(bitmap!!.asImageBitmap(), description, Modifier.sizeIn(maxWidth = 180.dp, maxHeight = 180.dp).padding(6.dp))
    else Text(description, Modifier.padding(14.dp))
}
@Composable
internal fun StickerDialog(vm: ChatViewModel, c: Conversation, dismiss: () -> Unit) {
    StickerLibraryPanel(vm, c, dismiss)
}
