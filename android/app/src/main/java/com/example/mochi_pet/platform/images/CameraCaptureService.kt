package com.example.mochi_pet.platform.images

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.net.toUri
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.R
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.images.CameraFailure

/** A bounded camera lease, never a resident service or a second task queue. */
class CameraCaptureService : Service() {
    private var requestId: String? = null
    private val camera get() = (application as MochiApplication).cameraRuntime

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(REQUEST_ID)
        if (id == null || camera.request.value?.id != id) {
            if (requestId == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (intent.action == STOP) {
            camera.cancelRequest(id)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        requestId = id
        try {
            val notifications = getSystemService(NotificationManager::class.java)
            notifications.createNotificationChannel(NotificationChannel(
                CHANNEL, getString(R.string.camera_notification_channel), NotificationManager.IMPORTANCE_LOW,
            ))
            val stop = PendingIntent.getService(this, 0,
                Intent(this, CameraCaptureService::class.java).setAction(STOP)
                    .setData("mochi://camera/$id".toUri()).putExtra(REQUEST_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle(getString(R.string.camera_notification_title))
                .setContentText(getString(R.string.camera_notification_text))
                .setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(0, getString(R.string.wake_notification_stop), stop)
                .build()
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0)
            if (!camera.serviceStarted(id)) stopSelf(startId)
        } catch (_: SecurityException) {
            camera.fail(id, CameraFailure(ToolErrorCode.PERMISSION_DENIED,
                "Android blocked camera access. Open Mochi and try again."))
            stopSelf(startId)
        } catch (_: IllegalStateException) {
            camera.fail(id, CameraFailure(ToolErrorCode.PERMISSION_DENIED,
                "Android blocked camera service startup. Open Mochi and try again."))
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        requestId?.let(camera::serviceStopped)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val REQUEST_ID = "camera_request_id"
        private const val STOP = "com.example.mochi_pet.CAMERA_STOP"
        private const val CHANNEL = "mochi-camera"
        private const val NOTIFICATION_ID = 7304
    }
}
