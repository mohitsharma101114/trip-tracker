package com.triptracker.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.preference.PreferenceManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var map: MapView
    private lateinit var btn: Button
    private lateinit var kmView: TextView
    private lateinit var timeView: TextView
    private lateinit var history: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var line: Polyline? = null

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(this, PreferenceManager.getDefaultSharedPreferences(this))
        Configuration.getInstance().userAgentValue = packageName
        setContentView(R.layout.activity_main)

        map = findViewById(R.id.map)
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.controller.setZoom(5.0)
        map.controller.setCenter(GeoPoint(22.97, 78.65))

        btn = findViewById(R.id.btn)
        kmView = findViewById(R.id.km)
        timeView = findViewById(R.id.time)
        history = findViewById(R.id.history)

        btn.setOnClickListener { toggle() }
        findViewById<Button>(R.id.bg).setOnClickListener { requestBackground() }

        ensurePerms()
        renderHistory()
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        btn.text = if (TripStore.tracking) "■ END TRIP" else "▶ START TRIP"
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        handler.removeCallbacks(tick)
    }

    private fun ensurePerms() {
        val need = ArrayList<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) ActivityCompat.requestPermissions(this, need.toTypedArray(), 1)
    }

    private fun requestBackground() {
        if (Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 2
            )
            Toast.makeText(this, "\"Allow all the time\" chunein", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Background location pehle se on hai", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggle() {
        val i = Intent(this, LocationService::class.java)
        if (!TripStore.tracking) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ensurePerms(); return
            }
            TripStore.reset()
            map.overlays.clear()
            line = null
            map.invalidate()
            ContextCompat.startForegroundService(this, i)
            btn.text = "■ END TRIP"
        } else {
            stopService(i)
            TripStore.tracking = false
            TripStore.saveTrip(this)
            btn.text = "▶ START TRIP"
            renderHistory()
        }
    }

    private fun refresh() {
        kmView.text = String.format("%.2f km", TripStore.distanceM / 1000.0)
        val dur = if (TripStore.startTime > 0) System.currentTimeMillis() - TripStore.startTime else 0
        timeView.text = fmtDur(dur)
        if (TripStore.tracking && TripStore.points.isNotEmpty()) drawLive()
    }

    private fun drawLive() {
        val pts = TripStore.points.map { GeoPoint(it.lat, it.lng) }
        if (line == null) {
            val pl = Polyline()
            pl.outlinePaint.strokeWidth = 12f
            pl.outlinePaint.color = 0xFF38BDF8.toInt()
            map.overlays.add(pl)
            line = pl
        }
        line!!.setPoints(pts)
        if (pts.isNotEmpty()) map.controller.animateTo(pts[pts.size - 1])
        map.invalidate()
    }

    private fun renderHistory() {
        history.removeAllViews()
        val arr = TripStore.loadArray(this)
        if (arr.length() == 0) {
            val t = TextView(this)
            t.text = "Abhi koi trip save nahi hai"
            t.setTextColor(0xFF94A3B8.toInt())
            t.setPadding(28, 28, 28, 28)
            history.addView(t)
            return
        }
        for (idx in arr.length() - 1 downTo 0) {
            val o = arr.getJSONObject(idx)
            val km = o.getDouble("km")
            val start = o.getLong("start")
            val end = o.getLong("end")
            val tv = TextView(this)
            tv.text = "${fmtDate(start)}\n${fmtTime(start)} → ${fmtTime(end)}   •   " +
                    "${String.format("%.2f", km)} km   •   ${fmtDur(end - start)}"
            tv.setTextColor(0xFFF1F5F9.toInt())
            tv.textSize = 15f
            tv.setPadding(28, 26, 28, 26)
            tv.setOnClickListener { showTrip(o) }
            history.addView(tv)
            val div = TextView(this)
            div.setBackgroundColor(0xFF334155.toInt())
            history.addView(div, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2))
        }
    }

    private fun showTrip(o: JSONObject) {
        if (TripStore.tracking) return
        map.overlays.clear()
        line = null
        val pts = o.getJSONArray("pts")
        val geo = ArrayList<GeoPoint>()
        for (i in 0 until pts.length()) {
            val p = pts.getJSONArray(i)
            geo.add(GeoPoint(p.getDouble(0), p.getDouble(1)))
        }
        if (geo.isEmpty()) return
        val pl = Polyline()
        pl.outlinePaint.strokeWidth = 12f
        pl.outlinePaint.color = 0xFF38BDF8.toInt()
        pl.setPoints(geo)
        map.overlays.add(pl)
        addMarker(geo[0], "Start")
        addMarker(geo[geo.size - 1], "End")
        map.zoomToBoundingBox(pl.bounds, true, 60)
        map.invalidate()
    }

    private fun addMarker(p: GeoPoint, title: String) {
        val m = Marker(map)
        m.position = p
        m.title = title
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        map.overlays.add(m)
    }

    private fun fmtDur(ms: Long): String {
        val s = ms / 1000
        return String.format("%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun fmtTime(t: Long) = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(t))
    private fun fmtDate(t: Long) = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(t))
}
