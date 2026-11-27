package com.mrfeng.kivotoschat
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun RoleAvatar(
    name: String, id: String, modifier: Modifier = Modifier,
    initialStyle: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(null, id) { value = withContext(Dispatchers.IO) { stickerFile(context,id)?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) } } }
    Surface(modifier.size(42.dp), shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
        if (bitmap != null) Image(bitmap!!.asImageBitmap(), "$name 的头像", Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
        else Box(contentAlignment = Alignment.Center) { Text(name.take(1), style = initialStyle) }
    }
}
@Composable
internal fun AvatarDialog(vm: ChatViewModel, c: Conversation, dismiss: () -> Unit) {
    var cropUri by remember {mutableStateOf<android.net.Uri?>(null)}
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> cropUri=uri }
    cropUri?.let{uri->AvatarCropDialog(uri,{vm.setAvatar(c.id,null,it)}){cropUri=null}}
    AlertDialog(onDismissRequest = dismiss, title = { Text("${c.name}的头像") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RoleAvatar(c.name,c.avatarId)
            Text("选择图片后可拖动和缩放裁剪，超过5MB自动压缩。保存在本机并纳入备份；动图取首帧，头像不会发送给AI。")
            TextButton(enabled = !vm.busy, onClick = { picker.launch(arrayOf("image/*")) }) { Text("选择或更换头像") }
            TextButton(enabled = !vm.busy && c.avatarId.isNotEmpty(), onClick = { vm.setAvatar(c.id,null) }) { Text("移除头像") }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("关闭") } })
}
