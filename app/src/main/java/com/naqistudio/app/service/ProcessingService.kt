package com.naqistudio.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.naqistudio.app.R
import com.naqistudio.app.core.util.CheckpointStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android 15/16 compliant `mediaProcessing` Foreground Service.
 *
 * Handles:
 * - Explicit cancel action from notification.
 * - Android 15/16 `onTimeout()` when reaching the 6h/24h background budget.
 * - Cooperates with [ChunkedMdxRunner]'s atomic per-chunk checkpoints for safe resume.
 */
class ProcessingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stopRequested = AtomicBoolean(false)
    private lateinit var checkpointStore: CheckpointStore

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        checkpointStore = CheckpointStore(File(filesDir, "checkpoints"))
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            stopRequested.set(true)
            updateNotification("جاري الإيقاف الآمن وحفظ التقدم...")
            return START_NOT_STICKY
        }

        stopRequested.set(false)
        val notification = buildNotification("جاري تجهيز محرك الفصل...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // Phase 2/3 UI connects active job parameters via ProcessingRepository / WorkRequest.
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Signals ChunkedMdxRunner to exit cleanly after the current chunk checkpoint is flushed.
        stopRequested.set(true)
        updateNotification("تم حفظ التقدم مؤقتاً بسبب حد النظام — يمكنك الاستئناف لاحقاً.")
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopRequested.set(true)
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val cancelIntent = Intent(this, ProcessingService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "إيقاف وحفظ", cancelPending)
            .build()
    }

    companion object {
        const val ACTION_START = "com.naqistudio.app.action.START_PROCESSING"
        const val ACTION_CANCEL = "com.naqistudio.app.action.CANCEL_PROCESSING"
        private const val CHANNEL_ID = "naqi_processing_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
