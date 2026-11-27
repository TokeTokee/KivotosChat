package com.mrfeng.kivotoschat

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun readComputerQr(resolver: ContentResolver, uri: Uri): DeviceConnectionInfo {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0) { "图片无法读取" }
    var sample = 1
    while (maxOf(options.outWidth, options.outHeight) / sample > 1800) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    val image = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: error("图片无法读取")
    try {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        val source = RGBLuminanceSource(image.width, image.height, pixels)
        val raw = try { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text }
            catch (_: com.google.zxing.ReaderException) { error("未找到二维码，请选择清晰的原图。") }
        return parseDeviceConnectionInfo(raw)
    } finally { image.recycle() }
}

@Composable
internal fun ScanComputerCode(onInvite: (DeviceConnectionInfo) -> Unit, onError: (String) -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val raw = result.contents
        if (raw != null) runCatching { parseDeviceConnectionInfo(raw) }.onSuccess(onInvite)
            .onFailure { onError("这不是有效的 KivotosChat 配对码。") }
        else if (result.originalIntent?.getBooleanExtra("MISSING_CAMERA_PERMISSION",false)==true) onError("相机权限未开启，也可以从图片识别。")
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            try { onInvite(withContext(Dispatchers.IO) { readComputerQr(resolver, uri) }) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { onError(e.message ?: "读取配对码失败") }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("对准电脑上的 KivotosChat 配对二维码").setBeepEnabled(false)) }) { Text("扫码连接电脑") }
        TextButton(onClick = { picker.launch("image/*") }) { Text("从图片识别") }
    }
}

@Composable
internal fun VerifyComputerDialog(invite: DeviceConnectionInfo, settings: DeviceSyncSettings, allowed: Boolean,
    askPermission: () -> Unit, saving: Boolean, close: () -> Unit, connect: () -> Unit) {
    val context = LocalContext.current
    var viaRelay by remember(invite) { mutableStateOf(false) }
    var attempt by remember(invite) { mutableIntStateOf(0) }
    var verified by remember(invite, attempt, viaRelay, allowed) { mutableStateOf<String?>(null) }
    var issue by remember(invite, attempt, viaRelay, allowed) { mutableStateOf("") }
    val needsPermission = !allowed && !viaRelay
    LaunchedEffect(invite, attempt, viaRelay, allowed) {
        try {
            if (viaRelay) {
                checkPairingRelay(settings, invite)
                verified = "服务器已响应。确认二维码来自自己的电脑后，手机会通过服务器交换数据。可在同步记录查看对端确认。"
            } else if (allowed) {
                val version = verifyComputerInvite(context, invite)
                verified = "已收到电脑的签名回执 $version。确认是自己的电脑后，两端会合并现有记录。"
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { issue = if (viaRelay) deviceSyncProblem(e) else e.message ?: "电脑未响应" }
    }
    AlertDialog(onDismissRequest = close, title = { Text("连接电脑") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(invite.address)
            Text(when {
                needsPermission -> "验证电脑需要局域网权限。"
                issue.isNotEmpty() -> issue
                verified != null -> verified.orEmpty()
                viaRelay -> "正在检查已配置的同步服务器…"
                else -> "正在等待电脑的签名回执…"
            })
            if (settings.tier == 3 && settings.server.isNotBlank() && settings.token.isNotBlank() &&
                (needsPermission || issue.isNotEmpty())) {
                TextButton(onClick = { viaRelay = !viaRelay }) { Text(if (viaRelay) "改用局域网" else "尝试通过服务器连接") }
            }
        }
    }, confirmButton = {
        when {
            needsPermission -> TextButton(onClick = askPermission) { Text("允许局域网访问") }
            issue.isNotEmpty() -> TextButton(onClick = { attempt++ }) { Text("重试验证") }
            else -> TextButton(enabled = verified != null && !saving, onClick = connect) { Text("连接并同步") }
        }
    }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}
