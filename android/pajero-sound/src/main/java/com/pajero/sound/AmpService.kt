package com.pajero.sound

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import com.pajero.sound.data.HiworldClient
import com.pajero.sound.data.MsClient
import com.pajero.sound.data.TrafficLog

/**
 * Lightweight foreground service for the Hiworld MT08 mode: keeps the process (and so [MsClient] + [HiworldClient])
 * alive with the UI closed, so the Teyes volume keeps reaching the amp and the box state is refreshed every 15 s.
 * Not used in the XP bridge mode (the bridge keeps its own state).
 *
 * UNVERIFIED on the CC3: whether the FYT launcher's task killer leaves a foreground service alone.
 */
class AmpService : Service() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        TrafficLog.note("SVC", "AmpService onCreate, entering foreground")
        startForeground(NOTIF_ID, notification())
        MsClient.start(this)
        HiworldClient.init(this)
        // ACC ON/OFF from com.syu.ms (plain implicit broadcast): a runtime receiver gets it whatever the targetSdk
        registerReceiver(accReceiver, IntentFilter().apply { ACC_ACTIONS.forEach { addAction(it) } })
    }

    private val accReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            TrafficLog.note("SVC", "broadcast ${i.action} (service receiver)")
            if (i.action in ACC_ON_ACTIONS) HiworldClient.onAccOn("service")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TrafficLog.note("SVC", "AmpService onStartCommand startId=$startId flags=$flags${if (intent == null) " (sticky restart)" else ""}")
        return START_STICKY
    }

    override fun onDestroy() {
        TrafficLog.note("SVC", "AmpService onDestroy")
        runCatching { unregisterReceiver(accReceiver) }
        MsClient.release("AmpService")
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        TrafficLog.note("SVC", "AmpService onTaskRemoved (UI swiped away)")
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        val b = if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.svc_channel), NotificationManager.IMPORTANCE_MIN))
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this).setPriority(Notification.PRIORITY_MIN)
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return b.setSmallIcon(R.drawable.ic_stat_amp)
            .setContentTitle(getString(R.string.svc_title))
            .setContentText(getString(R.string.svc_text))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "amp_link"
        private const val NOTIF_ID = 7

        /** FYT sleep/wake broadcasts sent by com.syu.ms (n1.u.l(), plain sendBroadcast, MS 26.0109). */
        val ACC_ON_ACTIONS = setOf("com.fyt.boot.ACCON", "com.glsx.boot.ACCON")
        val ACC_ACTIONS = ACC_ON_ACTIONS + setOf("com.fyt.boot.ACCOFF", "com.glsx.boot.ACCOFF")

        fun start(ctx: Context) {
            val i = Intent(ctx, AmpService::class.java)
            TrafficLog.note("SVC", "AmpService start requested")
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            }.onFailure { TrafficLog.error("SVC", "AmpService start failed", it) }
        }

        fun stop(ctx: Context) {
            TrafficLog.note("SVC", "AmpService stop requested")
            ctx.stopService(Intent(ctx, AmpService::class.java))
        }
    }
}

/**
 * Starts [AmpService] when the Hiworld box is selected: after a cold boot (BOOT_COMPLETED) and after FYT wakes from
 * sleep (`com.fyt.boot.ACCON`; FYT units normally sleep on ACC off instead of rebooting, so BOOT_COMPLETED alone
 * misses most engine starts). If the process is still alive, it also triggers an immediate full resend.
 *
 * targetSdk 25 so this manifest receiver gets the implicit ACCON broadcast (Android 8+ drops implicit broadcasts
 * for manifest receivers of apps targeting 26+). UNVERIFIED on the CC3: that the app is not left force-stopped
 * after sleep (a force-stopped app gets no broadcasts until it is opened again).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        TrafficLog.init(ctx)
        val box = ctx.getSharedPreferences("hiworld", 0).getString("box", null)
        val hw = box == com.pajero.sound.data.BoxType.HIWORLD.name
        TrafficLog.note("SVC", "${intent.action}, box=$box${if (hw) ", starting AmpService" else ""}")
        if (!hw) return
        AmpService.start(ctx)
        if (intent.action in AmpService.ACC_ON_ACTIONS) HiworldClient.onAccOn("manifest")
    }
}
