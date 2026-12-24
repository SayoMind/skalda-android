package com.skalda.feature.p2p

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.skalda.core.designsystem.R as DsR

/**
 * Foreground Service keeping active LAN P2P sessions & SHA-256 chunk transfers alive,
 * exposing Android 16 Live Update / progress status and a localized one-tap Stop action.
 */
class P2PForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "skalda_p2p_live"
        const val NOTIF_ID = 4201
        const val ACTION_STOP = "com.skalda.p2p.ACTION_STOP"
        const val EXTRA_STATUS = "status"
        const val EXTRA_PROGRESS = "progress"

        @Volatile
        var onStopRequested: (() -> Unit)? = null

        fun start(context: Context, status: String? = null, progress: Int = -1) {
            val intent = Intent(context, P2PForegroundService::class.java).apply {
                if (!status.isNullOrBlank()) putExtra(EXTRA_STATUS, status)
                putExtra(EXTRA_PROGRESS, progress)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, P2PForegroundService::class.java))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            onStopRequested?.invoke()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val title = getString(DsR.string.p2p_fgs_title)
        val status = intent?.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() }
            ?: getString(DsR.string.p2p_fgs_active)
        val stopLabel = getString(DsR.string.action_stop_p2p)
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1

        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, P2PForegroundService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(status)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, stopLabel, stopIntent)

        if (progress in 0..100) {
            builder.setProgress(100, progress, false)
        }

        val started = runCatching {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIF_ID, builder.build(), fgsType)
        }.isSuccess
        if (!started) {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        getString(DsR.string.p2p_fgs_title),
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
    }
}
