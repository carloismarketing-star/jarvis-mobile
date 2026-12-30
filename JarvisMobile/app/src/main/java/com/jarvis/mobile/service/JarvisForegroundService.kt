package com.jarvis.mobile.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jarvis.mobile.MainActivity
import com.jarvis.mobile.R

class JarvisForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasMicPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        createChannels(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_jarvis)
            .setContentTitle("Jarvis activo")
            .setContentText("Modo local, sin conexión")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        try {
            val type = if (Build.VERSION.SDK_INT >= 30) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else 0
            ServiceCompat.startForeground(this, STATUS_ID, notification, type)
        } catch (e: Exception) {
            // Android 14+ lo rechaza si la app no está visible o falta el permiso.
            Log.w(TAG, "No se pudo pasar a primer plano", e)
            stopSelf()
        }
        // No reiniciar solo: un FGS de micrófono no puede relanzarse desde segundo plano.
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        private const val TAG = "JarvisService"
        private const val CHANNEL_STATUS = "jarvis_status"
        private const val CHANNEL_ACTIONS = "jarvis_actions"
        private const val STATUS_ID = 1
        private const val ACTION_ID = 2

        private fun hasMicPermission(context: Context) = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        /** Llamar solo con la app visible. startService evita el crash si startForeground falla. */
        fun start(context: Context) {
            if (!hasMicPermission(context)) return
            try {
                context.startService(Intent(context, JarvisForegroundService::class.java))
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Inicio en segundo plano rechazado", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, JarvisForegroundService::class.java))
        }

        /** Android bloquea abrir apps desde segundo plano: se ofrece una notificación tocable. */
        fun notifyLaunch(context: Context, label: String, intent: Intent): Boolean {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return false
            createChannels(context)
            val pending = PendingIntent.getActivity(
                context, 1, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ACTIONS)
                .setSmallIcon(R.drawable.ic_jarvis)
                .setContentTitle("Tocá para abrir $label")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            return try {
                manager.notify(ACTION_ID, notification)
                true
            } catch (_: SecurityException) {
                false
            }
        }

        private fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_STATUS, "Estado", NotificationManager.IMPORTANCE_LOW)
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ACTIONS, "Acciones", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }
}
