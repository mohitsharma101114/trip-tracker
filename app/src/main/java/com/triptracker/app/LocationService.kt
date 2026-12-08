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
        if (loc.accuracy > 70f) return
        TripStore.add(loc.latitude, loc.longitude, System.currentTimeMillis())
        updateNotif()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, buildNotif())
        TripStore.tracking = true
        if (TripStore.points.isEmpty()) TripStore.reset()

        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L)
            .setMinUpdateIntervalMillis(3000L)
            .setMinUpdateDistanceMeters(5f)
            .build()
        try {
            client.requestLocationUpdates(req, callback, mainLooper)
        } catch (e: SecurityException) {
            // permission nahi mili
        }
        return START_STICKY
    }

    override fun onDestroy() {
        client.removeLocationUpdates(callback)
        TripStore.tracking = false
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

    private fun buildNotif(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val km = String.format("%.2f", TripStore.distanceM / 1000.0)
        return NotificationCompat.Builder(this, channelId())
            .setContentTitle("Trip chal rahi hai")
            .setContentText("Distance: $km km")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun updateNotif() {
        getSystemService(NotificationManager::class.java).notify(1, buildNotif())
    }
}
