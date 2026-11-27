package com.mrfeng.kivotoschat

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.LruCache
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

/** One process-wide controller: activity recreation cannot cancel an in-flight chat. */
internal object ChatRuntime {
    private var instance: ChatViewModel? = null
    private var application: Context? = null
    @Synchronized fun get(context: Context): ChatViewModel {
        ResourceSettings.load(context.applicationContext)
        application = context.applicationContext
        return instance ?: ChatViewModel(context.applicationContext).also { instance = it }
    }
    @Synchronized fun peek() = instance
    @Synchronized fun context() = application
}

internal object ChatNotifications {
    const val REQUEST_ID = 101
    private const val REQUEST_CHANNEL = "active-requests"
    private const val MESSAGE_CHANNEL = "character-messages"
    fun channels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(REQUEST_CHANNEL, "正在生成回复", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(MESSAGE_CHANNEL, "聊天消息", NotificationManager.IMPORTANCE_DEFAULT))
        manager.cancel("chat-inbox", 2054) // Replace the legacy combined preview.
    }
    private fun pending(context: Context, id: String? = null, mode: String? = null, messageId: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (id != null) {
            val destinationMode = mode?.let(::normalizeMode)
            intent.putExtra("conversationId", id).putExtra("chatMode", destinationMode).putExtra("messageId", messageId)
            intent.data = android.net.Uri.Builder().scheme("kivotoschat").authority("notification")
                .appendPath(id).appendPath(destinationMode.orEmpty()).appendPath(messageId.orEmpty()).build()
        }
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun messageTag(id: String, mode: String?) = "chat:" + draftKey(id, mode?.let(::normalizeMode) ?: "dialogue")

    private const val MESSAGE_ID = 2054
    private const val SENDER_TAG = "chat-sender:"
    private val avatarCache = LruCache<String, Bitmap>(32)
    private val recentlyPosted = mutableMapOf<String, Long>()
    private fun previewPrefs(context: Context) = context.getSharedPreferences("chat-notification-preview-v1", Context.MODE_PRIVATE)
    private fun canPost(context: Context) = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun activePreviews(context: Context, manager: NotificationManager): List<MessageNotificationPreview> {
        val active = manager.activeNotifications.asSequence().filter { it.id == MESSAGE_ID }
            .mapNotNull { it.tag?.takeIf { tag -> tag.startsWith(SENDER_TAG) }?.removePrefix(SENDER_TAG) }.toSet()
        // notify() can return before Android makes the new card visible to getActiveNotifications().
        val now = android.os.SystemClock.elapsedRealtime()
        recentlyPosted.entries.removeAll { it.key in active || now - it.value > 2000 }
        return readNotificationPreviews(previewPrefs(context).getString("rows", "").orEmpty())
            .filter { it.sender in active || it.sender in recentlyPosted }
    }

    @Synchronized
    fun clearMessage(context: Context, id: String, mode: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(messageTag(id, mode), 2000)
        manager.cancel("chat-inbox", MESSAGE_ID)
        val previous = activePreviews(context, manager)
        val remaining = previous.filterNot { it.owner == id && it.mode == normalizeMode(mode) }
        if (remaining.size != previous.size) updatePreviews(context, manager, previous, remaining, silent = true)
    }

    @Synchronized
    private fun mergePreviews(context: Context, additions: List<MessageNotificationPreview>) {
        if (additions.isEmpty() || !canPost(context)) return
        channels(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val previous = activePreviews(context, manager)
        val known = previous.mapTo(hashSetOf()) { it.owner to it.id }
        val fresh = additions.filterNot { (it.owner to it.id) in known }
        if (fresh.isEmpty()) return
        fun sameDelivery(placeholder: MessageNotificationPreview, body: MessageNotificationPreview): Boolean =
            placeholder.sender == body.sender && placeholder.owner == body.owner && placeholder.mode == body.mode &&
                (placeholder.cloudMessageId?.let { body.id.substringBeforeLast("-part-") == it }
                    ?: (kotlin.math.abs(placeholder.time - body.time) <= 2_000))
        val readBodies = fresh.filterNot { it.placeholder }
        val stillRelevant = previous.filterNot { it.placeholder && readBodies.any { body -> sameDelivery(it, body) } }
        val useful = fresh.filterNot { it.placeholder && previous.any { body -> !body.placeholder && sameDelivery(it, body) } }
        val rows = retainNotificationPreviews(mergeNotificationPreviews(stillRelevant, useful)
            .filterNot { ConversationPreferences(context).isMuted(it.owner) })
        updatePreviews(context, manager, previous, rows, silent = false)
    }

    private fun updatePreviews(context: Context, manager: NotificationManager, previous: List<MessageNotificationPreview>,
        rows: List<MessageNotificationPreview>, silent: Boolean) {
        val before = latestNotificationPerSender(previous)
        val after = latestNotificationPerSender(rows)
        previewPrefs(context).edit().putString("rows", encodeNotificationPreviews(rows)).apply()
        (before.keys - after.keys).forEach {
            recentlyPosted.remove(it)
            manager.cancel(SENDER_TAG + it, MESSAGE_ID)
        }
        if (!canPost(context)) return
        after.forEach { (sender, row) ->
            if (before[sender] != row) postPreview(context, manager, row, silent)
        }
    }

    private fun postPreview(context: Context, manager: NotificationManager, row: MessageNotificationPreview, silent: Boolean) {
        val notification = Notification.Builder(context, MESSAGE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(row.name).setContentText(notificationEllipsis(row.text, 84))
            .setStyle(Notification.BigTextStyle().bigText(row.text))
            .setLargeIcon(notificationAvatar(context, row.avatarId, row.name))
            .setShowWhen(true).setWhen(row.time)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
            .setContentIntent(pending(context, row.owner, row.mode, row.anchor))
            .setOnlyAlertOnce(silent).build()
        runCatching { manager.notify(SENDER_TAG + row.sender, MESSAGE_ID, notification) }
            .onSuccess { recentlyPosted[row.sender] = android.os.SystemClock.elapsedRealtime() }
    }

    private fun notificationAvatar(context: Context, avatarId: String, name: String): Bitmap {
        val file = stickerFile(context, avatarId)?.takeIf { it.isFile }
        val key = if (file == null) "name:" + name else avatarId + ":" + file.lastModified()
        avatarCache.get(key)?.let { return it }
        val image = file?.let {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(it.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 192) sample *= 2
            BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.color = Color.rgb(68, 108, 165)
        canvas.drawCircle(48f, 48f, 48f, paint)
        if (image != null) {
            val size = minOf(image.width, image.height)
            val x = (image.width - size) / 2
            val y = (image.height - size) / 2
            val circle = android.graphics.Path().apply { addCircle(48f, 48f, 48f, android.graphics.Path.Direction.CW) }
            canvas.clipPath(circle)
            canvas.drawBitmap(image, android.graphics.Rect(x, y, x + size, y + size),
                android.graphics.Rect(0, 0, 96, 96), paint)
            image.recycle()
        } else {
            paint.color = Color.WHITE
            paint.textSize = 45f
            paint.textAlign = Paint.Align.CENTER
            val initial = name.takeIf(String::isNotBlank)?.let { it.substring(0, it.offsetByCodePoints(0, 1)) } ?: "?"
            canvas.drawText(initial, 48f, 48f - (paint.ascent() + paint.descent()) / 2, paint)
        }
        avatarCache.put(key, bitmap)
        return bitmap
    }

    fun interactionPaused(context:Context,c:Conversation,reason:String){
        channels(context)
        if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
        val n=Notification.Builder(context,MESSAGE_CHANNEL).setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle(c.name+" · 自由互动暂停")
            .setContentText(reason.take(150)).setStyle(Notification.BigTextStyle().bigText(reason.take(600))).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(pending(context,c.id,c.mode)).build()
        runCatching{context.getSystemService(NotificationManager::class.java).notify(8000+(c.id.hashCode() and 0x0fffffff),n)}
    }
    fun clearMention(context: Context, id: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(id, 9000)
        manager.cancel(9000 + (id.hashCode() and 0x0fffffff))
    }
    fun mention(context:Context,c:Conversation,m:ChatMessage){
        if (ConversationPreferences(context).isMuted(c.id)) return
        channels(context)
        if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
        val n=Notification.Builder(context,MESSAGE_CHANNEL).setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("${m.speaker.ifBlank{c.name}} 在${c.name}提到了你")
            .setContentText(m.text.take(160)).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setLargeIcon(notificationAvatar(context, m.avatarId.ifBlank { chatMessageAvatar(c, m) }, m.speaker.ifBlank { c.name }))
            .setContentIntent(pending(context, c.id, m.mode, m.id)).build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(m.id, 9000, n) }
    }
    fun active(context: Context): Notification {
        channels(context)
        val stop = PendingIntent.getService(context, 1, Intent(context, ReplyForegroundService::class.java).setAction("stop"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(context, REQUEST_CHANNEL).setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("KivotosChat 正在生成回复").setContentText("可切换应用，完成后会结束运行")
            .setOngoing(true).setContentIntent(pending(context)).addAction(Notification.Action.Builder(null, "停止生成", stop).build()).build()
    }
    internal fun push(context:Context,message:NtfyMessage){
        if (message.owner?.let(ConversationPreferences(context)::isMuted) == true) return
        channels(context)
        if(Build.VERSION.SDK_INT>=33&&context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return
        val notification=Notification.Builder(context,MESSAGE_CHANNEL).setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(message.title.ifBlank{"KivotosChat"}).setContentText(message.text)
            .setStyle(Notification.BigTextStyle().bigText(message.text)).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(pending(context,message.owner,message.mode)).build()
        context.getSystemService(NotificationManager::class.java).notify(6000+(message.id.hashCode() and 0x0fffffff),notification)
    }
    private suspend fun notificationRole(context: Context, owner: String): Conversation? =
        withContext(Dispatchers.Main.immediate) {
            ChatRuntime.peek()?.conversations?.firstOrNull { it.id == owner }
        } ?: ChatStore(context.applicationContext).load().firstOrNull { it.id == owner }

    suspend fun cloudFallback(context: Context, event: NtfyMessage) {
        val owner = event.owner
        if (owner == null) { push(context, event); return }
        if (!canPost(context) || ConversationPreferences(context).isMuted(owner)) return
        val role = notificationRole(context, owner) ?: return
        val mode = event.mode ?: role.mode
        if (event.messageId != null && role.messages.any { it.id == event.messageId }) return
        mergePreviews(context, listOf(MessageNotificationPreview("ntfy:" + event.id, owner, mode, owner,
            role.name, "有新消息，打开查看", event.time * 1000L, 0, null, role.avatarId,
            placeholder = true, cloudMessageId = event.messageId)))
    }

    suspend fun cloudMessage(context: Context, event: NtfyMessage): Boolean {
        val owner = event.owner ?: return false
        if (!canPost(context) || ConversationPreferences(context).isMuted(owner)) return true
        val store = CloudStore(context)
        if (!store.owns(owner)) return false
        val role = notificationRole(context, owner) ?: return false
        val preview = cloudRequest(store.credentials.load(), "/cloud/inbox", org.json.JSONObject().put("id", owner), 4500)
        val items = preview.getJSONArray("messages")
        val item = (0 until items.length()).asSequence().map(items::getJSONObject).filter {
            event.mode == null || normalizeMode(it.optString("mode")) == event.mode
        }.let { matching ->
            if (event.messageId != null) matching.firstOrNull { it.optString("id") == event.messageId }
            else matching.filter { kotlin.math.abs(it.optLong("time") / 1000 - event.time) <= 120 }
                .maxByOrNull { it.optLong("time") }
        } ?: return false
        val root = item.getString("id")
        if (role.messages.any { it.id == root }) return true
        val parts = cloudMessageBurst(item.getString("text"), 0).first
        val mode = normalizeMode(item.optString("mode"))
        mergePreviews(context, parts.mapIndexed { index, body ->
            MessageNotificationPreview(if (index == 0) root else "$root-part-$index", owner, mode,
                owner, role.name, notificationEllipsis(body, 260), item.getLong("time"), index, null, role.avatarId)
        })
        return true
    }

    fun message(context: Context, id: String, name: String, mode: String? = null, delivered: List<ChatMessage>? = null,
        conversation: Conversation? = null) {
        if (ConversationPreferences(context).isMuted(id)) return
        val vm = ChatRuntime.peek()
        val role = conversation ?: vm?.conversations?.firstOrNull { it.id == id }
        val messages = delivered ?: listOfNotNull(role?.messages?.lastOrNull {
            !it.mine && (mode == null || it.mode == mode)
        })
        mergePreviews(context, messages.mapIndexedNotNull { index, message ->
            if (message.mine || !isUnreadCandidate(message, message.mode) ||
                message.mentionsUser || vm?.let { mentionsUser(message, it.userProfile) } == true) return@mapIndexedNotNull null
            val text = notificationEllipsis(message.text.ifBlank { if (message.stickerId.isNotBlank()) "发送了图片或表情" else "发送了附件" }, 260)
            val groupSpeaker = message.speaker.isNotBlank() && (role == null ||
                role.members.isNotEmpty() || role.interaction.kind == "world")
            val sender = if (groupSpeaker) message.speakerId.ifBlank {
                role?.members?.singleOrNull { it.name == message.speaker }?.id ?: "speaker:" + id + ":" + message.speaker
            } else id
            val avatar = message.avatarId.ifBlank { role?.let { chatMessageAvatar(it, message) }.orEmpty() }
            MessageNotificationPreview(message.id, id, message.mode, sender, message.speaker.ifBlank { name },
                text, message.time, index, message.id, avatar)
        })
    }
}

internal object RequestLifetime {
    private val controls = mutableSetOf<ReplyControl>()
    @Synchronized fun anyActive() = controls.isNotEmpty()
    @Synchronized fun stopAll() { controls.toList().forEach { it.stop() } }
    fun acquire(control: ReplyControl): AutoCloseable {
        synchronized(this) { controls.add(control) }
        val context = ChatRuntime.context()
        if (context != null && ChatRuntime.peek()?.foreground == true && !InteractionBackground.running) {
            try { context.startForegroundService(Intent(context, ReplyForegroundService::class.java)) }
            catch (_: Exception) { ChatRuntime.peek()?.error = "系统未允许启动后台请求保护；本次仍尝试连接，请暂时保持应用前台。" }
        }
        val closed = AtomicBoolean(false)
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) synchronized(this) {
                controls.remove(control)
                if (controls.isEmpty()) context?.stopService(Intent(context, ReplyForegroundService::class.java))
            }
        }
    }
}

class ReplyForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ChatNotifications.REQUEST_ID, ChatNotifications.active(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ChatNotifications.REQUEST_ID, ChatNotifications.active(this))
            if (intent?.action == "stop") { RequestLifetime.stopAll(); stopSelf(); return START_NOT_STICKY }
            if (wakeLock == null) wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KivotosChat:reply").apply { setReferenceCounted(false) }
            wakeLock?.acquire(180000)
            if (!RequestLifetime.anyActive()) stopSelf()
        } catch (_: Exception) { stopSelf() }
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) { RequestLifetime.stopAll(); stopSelf() }
    override fun onDestroy() {
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }
}

internal object OutreachScheduler {
    private const val JOB_ID = 31027
    fun refresh(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!enabled) { scheduler.cancel(JOB_ID); return }
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, OutreachJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15 * 60 * 1000L)
            .setPersisted(true).build()
        check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "系统未能登记后台主动联系任务，请重新保存设置。" }
    }
}

internal object CloudNotificationScheduler {
    const val JOB_ID = 31029

    fun refresh(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!enabled) {
            scheduler.cancel(JOB_ID)
            return
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return
        scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, OutreachJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(15 * 60 * 1000L)
            .setPersisted(true).build())
    }
}

internal object MomentReplyScheduler {
    const val JOB_ID = 31028
    fun refresh(context:Context, due:Long?, force:Boolean = false) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (due == null) { scheduler.cancel(JOB_ID); return }
        if (!force && scheduler.getPendingJob(JOB_ID)?.extras?.getLong("targetDue") == due) return
        val job = JobInfo.Builder(JOB_ID, ComponentName(context, OutreachJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setExtras(android.os.PersistableBundle().apply { putLong("targetDue",due) })
            .setMinimumLatency((due-System.currentTimeMillis()).coerceAtLeast(15_000))
            .setPersisted(true).build()
        scheduler.schedule(job)
    }
}

class OutreachJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val work = mutableMapOf<Int,Job>()
    override fun onStartJob(params: JobParameters): Boolean {
        val vm = ChatRuntime.get(this)
        val moment = params.jobId == MomentReplyScheduler.JOB_ID
        val cloud = params.jobId == CloudNotificationScheduler.JOB_ID
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                withTimeout(180000) {
                    withTimeout(15000) { while (!vm.loaded) delay(100) }
                    if (vm.loaded) {
                        if (moment) vm.checkMomentReplies()
                        else if (cloud) vm.collectCloudMessages(background = true)
                        else vm.checkOutreach(fromBackground = true)
                    }
                }
            } catch (_: CancellationException) { if (!moment && !cloud) vm.stopBackgroundOutreach() }
            catch (_: Exception) { /* A later check handles transient failures. */ }
            finally {
                work.remove(params.jobId)
                if (currentCoroutineContext().isActive) {
                    jobFinished(params, false)
                    if (moment) vm.refreshMomentReplyAlarm(force=true)
                }
            }
        }
        work[params.jobId] = job
        job.start()
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        val moment = params.jobId == MomentReplyScheduler.JOB_ID
        if (!moment && params.jobId != CloudNotificationScheduler.JOB_ID) ChatRuntime.peek()?.stopBackgroundOutreach()
        work.remove(params.jobId)?.cancel()
        return moment
    }
    override fun onDestroy() { ChatRuntime.peek()?.stopBackgroundOutreach(); scope.cancel(); super.onDestroy() }
}

internal object RequestDiagnostics {
    fun record(context: Context, text: String) {
        context.getSharedPreferences("request-diagnostics", Context.MODE_PRIVATE).edit()
            .putString("last", "${java.time.LocalDateTime.now()}\n${text.take(600)}").apply()
    }
    fun read(context: Context) = context.getSharedPreferences("request-diagnostics", Context.MODE_PRIVATE)
        .getString("last", "尚无请求失败记录").orEmpty()
}
