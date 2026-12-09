package com.triptracker.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.location.Location
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/** Foreground service: background me (screen off ho ya app band ho) location capture karta rehta hai. */
class LocationService : Service() {

    private lateinit var client: FusedLocationProviderClient
    private lateinit var callback: LocationCallback
    private var requested = false

    override fun onCreate() {
        super.onCreate()
        client = LocationServices.getFusedLocationProviderClient(this)
        callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                for (loc in result.locations) handle(loc)
            }
        }
    }

    private fun handle(loc: Location) {
        if (!TripStore.tracking) { stopTracking(); return }
        if (loc.accuracy > 50f) return
        val reachedStart = TripStore.add(this, loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis())
        if (reachedStart) {
            TripStore.finish(this, auto = true)
            showEndedNotif()
            stopTracking()
            return
        }
        updateNotif()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(1, buildNotif())
        } catch (e: Exception) {
            // Background se location service shuru karne ki ijazat nahi mili
            stopSelf()
            return START_NOT_STICKY
        }
        // Android ne app band karke service dubara chalayi -> adhoori trip wapas laao
        if (!TripStore.tracking && !TripStore.restoreLive(this)) {
            stopTracking()
            return START_NOT_STICKY
        }

        if (!requested) {
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L)
                .setMinUpdateIntervalMillis(3000L)
                .build()
            try {
                client.requestLocationUpdates(req, callback, mainLooper)
                requested = true
            } catch (e: SecurityException) {
                // permission nahi mili
            }
        }
        return START_STICKY
    }

    private fun stopTracking() {
        if (requested) client.removeLocationUpdates(callback)
        requested = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (requested) client.removeLocationUpdates(callback)
        requested = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun channelId(): String {
        val id = "trip_tracking"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(id, "Trip Tracking", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        return id
    }

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildNotif(): Notification {
        val km = String.format("%.2f", TripStore.distanceM / 1000.0)
        val stop = TripStore.currentStop
        val text = if (stop != null)
            "Distance: $km km  •  Yahan ${fmtMin(stop.durationMs)} se ruke hain"
        else "Distance: $km km  •  Ruke: ${TripStore.stops.size} jagah"
        return NotificationCompat.Builder(this, channelId())
            .setContentTitle("Trip chal rahi hai")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotif() {
        getSystemService(NotificationManager::class.java).notify(1, buildNotif())
    }

    private fun showEndedNotif() {
        val km = String.format("%.2f", TripStore.distanceM / 1000.0)
        val n = NotificationCompat.Builder(this, channelId())
            .setContentTitle("Trip apne aap khatam ho gayi")
            .setContentText("Start point par wapas pahunch gaye  •  $km km  •  ${TripStore.stops.size} jagah ruke")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(openAppIntent())
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(2, n)
    }

    companion object {
        fun fmtMin(ms: Long): String {
            val m = ms / 60000
            return if (m >= 60) "${m / 60} ghante ${m % 60} min" else "$m min"
        }
    }
}
