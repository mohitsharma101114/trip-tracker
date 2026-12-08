package com.triptracker.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Pt(val lat: Double, val lng: Double, val t: Long)

/** Trip ka saara data yahaan rakha jaata hai. Service aur Activity dono isi ko use karte hain. */
object TripStore {

    var tracking = false
    var startTime = 0L
    var points = ArrayList<Pt>()
    var distanceM = 0.0

    fun reset() {
        startTime = System.currentTimeMillis()
        points = ArrayList()
        distanceM = 0.0
    }

    fun add(lat: Double, lng: Double, t: Long) {
        if (points.isNotEmpty()) {
            val last = points[points.size - 1]
            val d = haversine(last.lat, last.lng, lat, lng)
            // bahut chhoti ya galat GPS jump ko filter karo
            if (d < 3.0) return
            distanceM += d
        }
        points.add(Pt(lat, lng, t))
    }

    fun haversine(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6371000.0
        val dLa = Math.toRadians(la2 - la1)
        val dLo = Math.toRadians(lo2 - lo1)
        val a = sin(dLa / 2).pow(2.0) +
                cos(Math.toRadians(la1)) * cos(Math.toRadians(la2)) * sin(dLo / 2).pow(2.0)
        return 2 * r * asin(sqrt(a))
    }

    private fun prefs(c: Context) =
        c.getSharedPreferences("trips", Context.MODE_PRIVATE)

    fun loadArray(c: Context): JSONArray {
        return try {
            JSONArray(prefs(c).getString("list", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }
    }

    /** Trip khatam hone par use permanent list me save karo. */
    fun saveTrip(c: Context) {
        if (points.size < 2) return
        val arr = loadArray(c)
        val o = JSONObject()
        o.put("start", startTime)
        o.put("end", System.currentTimeMillis())
        o.put("km", distanceM / 1000.0)
        val pts = JSONArray()
        for (p in points) {
            val po = JSONArray()
            po.put(p.lat)
            po.put(p.lng)
            po.put(p.t)
            pts.put(po)
        }
        o.put("pts", pts)
        arr.put(o)
        prefs(c).edit().putString("list", arr.toString()).apply()
    }
}
