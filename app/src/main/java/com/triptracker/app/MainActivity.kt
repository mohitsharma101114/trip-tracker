package com.triptracker.app

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.preference.PreferenceManager
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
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
    private lateinit var stopInfo: TextView
    private lateinit var history: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var line: Polyline? = null
    private val liveStopMarkers = ArrayList<Marker>()
    private var liveStopsDrawn = -1
    private var wasTracking = false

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
        stopInfo = findViewById(R.id.stopInfo)
        history = findViewById(R.id.history)

        btn.setOnClickListener { toggle() }
        findViewById<Button>(R.id.bg).setOnClickListener { requestBackground() }
        val ver = findViewById<TextView>(R.id.version)
        ver.text = "v${BuildConfig.VERSION_CODE}  •  Update check"
        ver.setOnClickListener {
            if (TripStore.tracking) toast("Trip chalte waqt update nahi hoga, pehle END karein")
            else Updater.check(this, manual = true)
        }

        ensurePerms()

        // Phone/app band hone se adhoori trip reh gayi thi -> wapas chalu karo
        if (!TripStore.tracking && TripStore.hasLiveTrip(this) && hasFineLocation()) {
            if (TripStore.restoreLive(this)) {
                ContextCompat.startForegroundService(this, Intent(this, LocationService::class.java))
                toast("Adhoori trip wapas chalu ki gayi")
            }
        }
        wasTracking = TripStore.tracking
        renderHistory()
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        updateButton()
        handler.post(tick)
        if (!TripStore.tracking) Updater.check(this)
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        handler.removeCallbacks(tick)
    }

    private fun hasFineLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

    private fun ensurePerms() {
        val need = ArrayList<String>()
        if (!hasFineLocation()) need.add(Manifest.permission.ACCESS_FINE_LOCATION)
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
            toast("\"Allow all the time\" chunein")
        } else {
            toast("Background location pehle se on hai")
        }
    }

    private fun updateButton() {
        btn.text = if (TripStore.tracking) "■ END TRIP" else "▶ START TRIP"
    }

    private fun toggle() {
        val i = Intent(this, LocationService::class.java)
        if (!TripStore.tracking) {
            if (!hasFineLocation()) { ensurePerms(); return }
            TripStore.begin(this)
            clearMap()
            ContextCompat.startForegroundService(this, i)
            wasTracking = true
        } else {
            // Pehle trip band karo (timer yahin ruk jayega), fir service
            TripStore.finish(this)
            stopService(i)
            wasTracking = false
            onTripEnded(auto = false)
        }
        updateButton()
        refresh()
    }

    private fun onTripEnded(auto: Boolean) {
        renderHistory()
        if (auto) toast("Start point par wapas aa gaye — trip apne aap khatam ho gayi")
        // Abhi khatam hui trip ko map par stops ke saath dikhao
        val arr = TripStore.loadArray(this)
        if (arr.length() > 0) showTrip(arr.getJSONObject(arr.length() - 1), showList = TripStore.stops.isNotEmpty())
    }

    private fun clearMap() {
        map.overlays.clear()
        line = null
        liveStopMarkers.clear()
        liveStopsDrawn = -1
        map.invalidate()
    }

    private fun refresh() {
        // Service ne trip apne aap khatam kar di (start point par wapas aaye)
        if (wasTracking && !TripStore.tracking) {
            wasTracking = false
            updateButton()
            onTripEnded(auto = TripStore.lastAutoEnded)
        }

        kmView.text = String.format("%.2f km", TripStore.distanceM / 1000.0)
        timeView.text = fmtDur(TripStore.elapsedMs())

        if (TripStore.tracking) {
            val cur = TripStore.currentStop
            val n = TripStore.stops.size
            val txt = when {
                cur != null -> "⏸ Aap yahan ${fmtMin(cur.durationMs)} se ruke hain (${fmtTime(cur.start)} se)" +
                        if (n > 1) "  •  Kul $n jagah ruke" else ""
                n > 0 -> "Ab tak $n jagah ruke  •  Kul ${fmtMin(TripStore.stops.sumOf { it.durationMs })}"
                else -> ""
            }
            stopInfo.text = txt
            stopInfo.visibility = if (txt.isEmpty()) View.GONE else View.VISIBLE
            if (TripStore.points.isNotEmpty()) drawLive()
        } else {
            stopInfo.visibility = View.GONE
        }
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

        // Stops ke marker (sirf jab badle)
        val stops = TripStore.stops
        if (stops.size != liveStopsDrawn) {
            for (m in liveStopMarkers) map.overlays.remove(m)
            liveStopMarkers.clear()
            stops.forEachIndexed { idx, s ->
                liveStopMarkers.add(addMarker(GeoPoint(s.lat, s.lng), "Stop ${idx + 1}", ""))
            }
            liveStopsDrawn = stops.size
        }
        stops.forEachIndexed { idx, s ->
            if (idx < liveStopMarkers.size) liveStopMarkers[idx].snippet = stopLine(s)
        }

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
            val stops = TripStore.parseStops(o.optJSONArray("stops"))
            val tv = TextView(this)
            var txt = "${fmtDate(start)}\n${fmtTime(start)} → ${fmtTime(end)}   •   " +
                    "${String.format("%.2f", km)} km   •   ${fmtDur(end - start)}"
            if (stops.isNotEmpty()) {
                txt += "\n⏸ ${stops.size} jagah ruke  •  ${fmtMin(stops.sumOf { it.durationMs })}  (dekhne ke liye tap karein)"
            }
            if (o.optBoolean("auto", false)) txt += "\n✓ Start point par wapas aakar apne aap END"
            tv.text = txt
            tv.setTextColor(0xFFF1F5F9.toInt())
            tv.textSize = 15f
            tv.setPadding(28, 26, 28, 26)
            tv.setOnClickListener { showTrip(o, showList = true) }
            history.addView(tv)
            val div = TextView(this)
            div.setBackgroundColor(0xFF334155.toInt())
            history.addView(div, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 2))
        }
    }

    private fun showTrip(o: JSONObject, showList: Boolean) {
        if (TripStore.tracking) return
        clearMap()
        val pts = o.getJSONArray("pts")
        val geo = ArrayList<GeoPoint>()
        for (i in 0 until pts.length()) {
            val p = pts.getJSONArray(i)
            geo.add(GeoPoint(p.getDouble(0), p.getDouble(1)))
        }
        val stops = TripStore.parseStops(o.optJSONArray("stops"))
        if (geo.isEmpty() && stops.isEmpty()) return

        if (geo.size >= 2) {
            val pl = Polyline()
            pl.outlinePaint.strokeWidth = 12f
            pl.outlinePaint.color = 0xFF38BDF8.toInt()
            pl.setPoints(geo)
            map.overlays.add(pl)
            map.zoomToBoundingBox(pl.bounds, true, 60)
        } else if (geo.isNotEmpty()) {
            map.controller.setZoom(16.0)
            map.controller.setCenter(geo[0])
        }
        if (geo.isNotEmpty()) {
            addMarker(geo[0], "Start", fmtTime(o.getLong("start")))
            addMarker(geo[geo.size - 1], "End", fmtTime(o.getLong("end")))
        }
        stops.forEachIndexed { idx, s ->
            addMarker(GeoPoint(s.lat, s.lng), "Stop ${idx + 1}", stopLine(s))
        }
        map.invalidate()

        if (showList && stops.isNotEmpty()) showStopsDialog(stops)
    }

    private fun stopLine(s: Stop) =
        "${fmtTime(s.start)} – ${fmtTime(s.end)}  (${fmtMin(s.durationMs)} ruke)"

    /** Kahan kahan ruke aur kitni der — list dikhao, jagah ka naam background me dhoondo */
    private fun showStopsDialog(stops: List<Stop>) {
        val names = arrayOfNulls<String>(stops.size)
        fun build(): String {
            val sb = StringBuilder()
            stops.forEachIndexed { i, s ->
                sb.append("${i + 1}. ${stopLine(s)}\n")
                sb.append("    📍 ").append(names[i] ?: String.format("%.5f, %.5f", s.lat, s.lng)).append("\n\n")
            }
            sb.append("Kul ruke: ${fmtMin(stops.sumOf { it.durationMs })}")
            return sb.toString()
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Kahan kahan ruke (${stops.size})")
            .setMessage(build())
            .setPositiveButton("OK", null)
            .show()

        if (!Geocoder.isPresent()) return
        Thread {
            val gc = Geocoder(this, Locale.getDefault())
            stops.forEachIndexed { i, s ->
                try {
                    @Suppress("DEPRECATION")
                    val list = gc.getFromLocation(s.lat, s.lng, 1)
                    val a = list?.firstOrNull()
                    if (a != null) {
                        names[i] = a.getAddressLine(0) ?: listOfNotNull(a.subLocality, a.locality).joinToString(", ")
                    }
                } catch (_: Exception) {}
            }
            runOnUiThread { if (dlg.isShowing) dlg.setMessage(build()) }
        }.start()
    }

    private fun addMarker(p: GeoPoint, title: String, snippet: String): Marker {
        val m = Marker(map)
        m.position = p
        m.title = title
        m.snippet = snippet
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        map.overlays.add(m)
        return m
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun fmtDur(ms: Long): String {
        val s = ms / 1000
        return String.format("%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun fmtMin(ms: Long) = LocationService.fmtMin(ms)
    private fun fmtTime(t: Long) = SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(t))
    private fun fmtDate(t: Long) = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(t))
}
