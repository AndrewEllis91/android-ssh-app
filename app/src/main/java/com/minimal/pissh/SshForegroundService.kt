package com.minimal.pissh

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

class SshForegroundService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): SshForegroundService = this@SshForegroundService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val clients = ConcurrentHashMap<Int, SshClient>()
    private val clientStateJobs = ConcurrentHashMap<Int, Job>()
    private val hostLabels = ConcurrentHashMap<Int, String>()

    private var wakeLock: PowerManager.WakeLock? = null
    private var currentHostname: String = "Raspberry Pi"
    private var isForegroundStarted: Boolean = false

    var onUserDisconnectAllAction: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    fun getOrCreateClient(tabId: Int): SshClient {
        clients[tabId]?.let { return it }
        val newClient = SshClient()
        val existing = clients.putIfAbsent(tabId, newClient)
        if (existing != null) {
            newClient.close()
            return existing
        }
        val job = serviceScope.launch {
            newClient.isConnected.collect {
                refreshForegroundState()
            }
        }
        clientStateJobs[tabId] = job
        return newClient
    }

    fun getClient(tabId: Int): SshClient? = clients[tabId]

    fun setSessionLabel(tabId: Int, label: String) {
        if (label.isNotBlank()) {
            hostLabels[tabId] = label
            if (isForegroundStarted) {
                refreshForegroundState()
            }
        }
    }

    fun removeClient(tabId: Int) {
        clientStateJobs.remove(tabId)?.cancel()
        hostLabels.remove(tabId)
        clients.remove(tabId)?.close()
        refreshForegroundState()
    }

    fun disconnectAll() {
        clients.values.toList().forEach { it.disconnect() }
        stopSessionForeground()
    }

    fun hasConnectedSessions(): Boolean = clients.values.any { it.isConnected.value }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SESSION -> {
                val tabId = intent.getIntExtra(EXTRA_TAB_ID, -1)
                val host = intent.getStringExtra(EXTRA_HOSTNAME)?.ifBlank { "Raspberry Pi" } ?: "Raspberry Pi"
                if (tabId >= 0) {
                    hostLabels[tabId] = host
                }
                startSessionForeground(host)
            }
            ACTION_DISCONNECT -> {
                onUserDisconnectAllAction?.invoke()
                disconnectAll()
            }
        }
        return START_NOT_STICKY
    }

    fun startSessionForeground(hostname: String) {
        currentHostname = hostname
        acquireWakeLock()
        val connectedIds = clients.entries.filter { it.value.isConnected.value }.map { it.key }
        val notification = buildNotificationForActiveSessions(connectedIds, hostname)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        isForegroundStarted = true
    }

    fun stopSessionForeground() {
        releaseWakeLock()
        if (isForegroundStarted) {
            isForegroundStarted = false
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun refreshForegroundState() {
        val connectedIds = clients.entries.filter { it.value.isConnected.value }.map { it.key }
        if (connectedIds.isEmpty()) {
            if (isForegroundStarted) {
                stopSessionForeground()
            }
        } else if (isForegroundStarted) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(
                NOTIFICATION_ID,
                buildNotificationForActiveSessions(connectedIds, currentHostname)
            )
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PiSSH::SessionWakeLock").apply {
            setReferenceCounted(false)
            // 4-hour safety ceiling to guarantee zero runaway battery drain
            acquire(4 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Active SSH Session",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps active SSH connections alive while switching apps"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotificationForActiveSessions(
        connectedIds: List<Int>,
        fallbackHostname: String
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disconnectIntent = Intent(this, SshForegroundService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val disconnectPendingIntent = PendingIntent.getService(
            this,
            1,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val isMultiple = connectedIds.size > 1
        val title = if (isMultiple) {
            "${connectedIds.size} Active SSH Sessions"
        } else {
            val singleLabel = connectedIds.firstOrNull()?.let { hostLabels[it] } ?: fallbackHostname
            "SSH Session Active — Connected to $singleLabel"
        }
        val text = if (isMultiple) {
            "Tap to switch terminals"
        } else {
            "Tap to return to terminal"
        }
        val actionLabel = if (isMultiple) "Disconnect All" else "Disconnect"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                actionLabel,
                disconnectPendingIntent
            )
            .build()
    }

    private fun closeAllClients() {
        clientStateJobs.values.toList().forEach { it.cancel() }
        clientStateJobs.clear()
        hostLabels.clear()
        clients.values.toList().forEach { it.close() }
        clients.clear()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Zero background idle drain when user swipes the app away
        closeAllClients()
        stopSessionForeground()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseWakeLock()
        closeAllClients()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "pissh_active_session"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START_SESSION = "com.minimal.pissh.action.START_SESSION"
        const val ACTION_DISCONNECT = "com.minimal.pissh.action.DISCONNECT"
        const val EXTRA_HOSTNAME = "extra_hostname"
        const val EXTRA_TAB_ID = "extra_tab_id"
    }
}
