package com.birkneo.Renai.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.birkneo.Renai.di.GemmaContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ModelPersistenceService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var generationWakeLock: PowerManager.WakeLock? = null
    private var generationIsActive = false
    private val renewGenerationWakeLock = object : Runnable {
        override fun run() {
            if (!generationIsActive) return
            releaseWakeLock()
            acquireWakeLock()
            mainHandler.postDelayed(this, ModelPersistenceWakeLockPolicy.RENEWAL_INTERVAL_MILLIS)
        }
    }

    companion object {
        private const val CHANNEL_ID = "gemma_model_persistence"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.birkneo.Renai.STOP_SERVICE"
        private const val EXTRA_IS_GENERATING = "is_generating"
        private const val EXTRA_STATUS_TITLE = "status_title"
        private const val EXTRA_STATUS_SUBTITLE = "status_subtitle"
        private const val EXTRA_SESSION_ID = "session_id"
        const val EXTRA_ASSISTANT_HANDOFF_SESSION_ID = "extra_assistant_handoff_session_id"

        fun start(context: Context) {
            val intent = Intent(context, ModelPersistenceService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ModelPersistenceService::class.java)
            context.stopService(intent)
        }

        fun updateStatus(
            context: Context,
            isGenerating: Boolean,
            statusTitle: String? = null,
            statusSubtitle: String? = null,
            sessionId: String? = null
        ) {
            val intent = Intent(context, ModelPersistenceService::class.java).apply {
                putExtra(EXTRA_IS_GENERATING, isGenerating)
                statusTitle?.let { putExtra(EXTRA_STATUS_TITLE, it) }
                statusSubtitle?.let { putExtra(EXTRA_STATUS_SUBTITLE, it) }
                sessionId?.let { putExtra(EXTRA_SESSION_ID, it) }
            }
            runCatching {
                context.startForegroundService(intent)
            }.onFailure {
                runCatching { context.startService(intent) }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cleanupAndStop()
            return START_NOT_STICKY
        }

        val isGenerating = intent?.getBooleanExtra(EXTRA_IS_GENERATING, false) ?: false
        val statusTitle = intent?.getStringExtra(EXTRA_STATUS_TITLE)
        val statusSubtitle = intent?.getStringExtra(EXTRA_STATUS_SUBTITLE)
        val sessionId = intent?.getStringExtra(EXTRA_SESSION_ID)

        setGenerationWakeLockActive(isGenerating)

        createNotificationChannel()
        startForeground(
            NOTIFICATION_ID,
            createNotification(
                isGenerating = isGenerating,
                customTitle = statusTitle,
                customSubtitle = statusSubtitle,
                sessionId = sessionId
            )
        )

        return START_STICKY
    }

    private fun acquireWakeLock() {
        runCatching {
            val lock = generationWakeLock ?: run {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Renai::AssistantInferenceWakeLock").apply {
                    setReferenceCounted(false)
                }.also { generationWakeLock = it }
            }
            if (!lock.isHeld) {
                lock.acquire(ModelPersistenceWakeLockPolicy.ACQUISITION_TIMEOUT_MILLIS)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            generationWakeLock?.let {
                if (it.isHeld) {
                    it.release()
                }
            }
        }
    }

    private fun setGenerationWakeLockActive(active: Boolean) {
        generationIsActive = active
        mainHandler.removeCallbacks(renewGenerationWakeLock)
        if (active) {
            releaseWakeLock()
            acquireWakeLock()
            mainHandler.postDelayed(
                renewGenerationWakeLock,
                ModelPersistenceWakeLockPolicy.RENEWAL_INTERVAL_MILLIS
            )
        } else {
            releaseWakeLock()
        }
    }

    override fun onDestroy() {
        setGenerationWakeLockActive(false)
        val appCtx = applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                GemmaContainer.getGemmaInference(appCtx).close()
            } catch (_: Throwable) {}
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun cleanupAndStop() {
        setGenerationWakeLockActive(false)
        serviceScope.launch {
            try {
                GemmaContainer.getGemmaInference(applicationContext).close()
            } catch (_: Throwable) {
            } finally {
                withContext(Dispatchers.Main) {
                    stopSelf()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val name = "Renai AI Engine Status"
        val descriptionText = "Ensures local AI inference and Digital Assistant overlay continue seamlessly in the background"
        val importance = NotificationManager.IMPORTANCE_LOW
        val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
            description = descriptionText
        }
        val notificationManager: NotificationManager =
            getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    private fun createNotification(
        isGenerating: Boolean = false,
        customTitle: String? = null,
        customSubtitle: String? = null,
        sessionId: String? = null
    ): Notification {
        val mainActivityClass = Class.forName("com.birkneo.Renai.MainActivity")
        val pendingIntent: PendingIntent =
            Intent(this, mainActivityClass).apply {
                if (!sessionId.isNullOrBlank()) {
                    putExtra(EXTRA_ASSISTANT_HANDOFF_SESSION_ID, sessionId)
                }
            }.let { notificationIntent ->
                PendingIntent.getActivity(
                    this,
                    sessionId?.hashCode() ?: 0,
                    notificationIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            }

        val title = customTitle ?: if (isGenerating) "Renai AI is Generating..." else "Renai AI Active"
        val text = customSubtitle ?: if (isGenerating) {
            "Generating response in the background. Tap to open chat."
        } else {
            "Local AI is resident in memory and ready for instant Assistant invocation."
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }
}
