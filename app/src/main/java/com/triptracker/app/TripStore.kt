package com.triptracker.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Pt(val lat: Double, val lng: Double, val t: Long)

/** Ek jagah jahan user ruka. start/end = kab pahuncha, kab nikla. */
data class Stop(val lat: Double, val lng: Double, val start: Long, var end: Long) {
    val durationMs get() = end - start
}

/** Trip ka saara data yahaan rakha jaata hai. Service aur Activity dono isi ko use karte hain. */
object TripStore {

    // ===== Settings (zarurat ho to yahan badlein) =====
    /** Itne meter ke andar rahe to "ek hi jagah" maana jayega */
    const val STOP_RADIUS_M = 500.0
    /** Kam se kam itni der ek jagah rahe tabhi "ruke" maana jayega */
    const val MIN_STOP_MS = 10 * 60 * 1000L          // 10 minute
    /** Start point ke itne meter andar wapas aaye to trip apne aap END */
    const val HOME_RADIUS_M = 500.0
    /** Pehle start se itna door jana zaroori hai, tabhi auto-end active hoga */
    const val LEAVE_HOME_M = 800.0
    /** GPS ki chhoti hilne-dulne (drift) ko km me na jodo */
    private const val MIN_MOVE_M = 25.0
    /** Stop pakka hone par sirf itne meter ke andar wala drift hataya jayega */
    private const val SETTLE_M = 150.0
    /** Isse tez "chhalang" GPS ki galti hai (≈250 km/h) */
    private const val MAX_SPEED_MS = 70.0

    var tracking = false
    var startTime = 0L
    var endTime = 0L
    var points = ArrayList<Pt>()
    var distanceM = 0.0
    var stops = ArrayList<Stop>()
    var currentStop: Stop? = null
    var lastAutoEnded = false

    private var startPt: Pt? = null
    private var leftStart = false
    private var anchor: Pt? = null       // jahan se "shayad ruke hain" shuru hua
    private var anchorDist = 0.0         // us waqt tak ka distance
    private var anchorIdx = 0            // us waqt points list ka index
    private var lastFix: Pt? = null
    private var lastLiveSave = 0L

    /** Nayi trip shuru */
    fun begin(c: Context) {
        tracking = true
        startTime = System.currentTimeMillis()
        endTime = 0L
        points = ArrayList()
        distanceM = 0.0
        stops = ArrayList()
        currentStop = null
        startPt = null
        leftStart = false
        anchor = null
        anchorDist = 0.0
        anchorIdx = 0
        lastFix = null
        lastAutoEnded = false
        saveLive(c, force = true)
    }

    /** Timer ke liye: trip chal rahi ho to ab tak, khatam ho gayi to fixed time */
    fun elapsedMs(): Long = when {
        tracking && startTime > 0 -> System.currentTimeMillis() - startTime
        endTime > 0 && startTime > 0 -> endTime - startTime
        else -> 0L
    }

    /**
     * Naya GPS point. true return kare to matlab user start point par wapas aa gaya
     * aur trip apne aap khatam honi chahiye.
     */
    fun add(c: Context, lat: Double, lng: Double, accuracy: Float, t: Long): Boolean {
        if (!tracking) return false
        val p = Pt(lat, lng, t)

        if (startPt == null) {
            startPt = p
            points.add(p)
            anchor = p; anchorDist = 0.0; anchorIdx = 0; lastFix = p
            saveLive(c, force = true)
            return false
        }

        // GPS ki galat chhalang ignore karo
        val last = points[points.size - 1]
        val dLast = dist(last, p)
        val dt = (t - last.t) / 1000.0
        if (dt > 0 && dLast / dt > MAX_SPEED_MS && dLast > 300) return false

        val a = anchor ?: last.also { anchor = it; anchorDist = distanceM; anchorIdx = points.size - 1 }
        val inCluster = dist(a, p) <= STOP_RADIUS_M

        if (inCluster) {
            val prev = lastFix ?: a
            lastFix = p
            if (currentStop == null && t - a.t >= MIN_STOP_MS) {
                confirmStop(a, t, p)
                saveLive(c, force = true)
            }
            if (currentStop != null) {
                // Ruke hue hain: km nahi badhega
                currentStop!!.end = t
                saveLive(c)
                return checkHome(p)
            }
            // GPS band tha aur lambi der baad point aaya (phone so gaya) -> bhi ruke the
            if (t - prev.t >= MIN_STOP_MS) {
                confirmStop(a, t, p)
                saveLive(c, force = true)
                return checkHome(p)
            }
        } else {
            // 500 m ke bahar nikal gaye
            val prev = lastFix ?: a
            if (currentStop == null && t - prev.t >= MIN_STOP_MS) {
                // Beech me updates nahi aaye, par itni der wahin the
                confirmStop(a, t, prev)
            }
            currentStop?.let { it.end = maxOf(it.end, prev.t) }
            currentStop = null
        }

        // Distance jodna (chhota drift ignore)
        val minMove = max(MIN_MOVE_M, accuracy.toDouble())
        val lastAccepted = points[points.size - 1]
        val d = dist(lastAccepted, p)
        if (d >= minMove) {
            distanceM += d
            points.add(p)
        }

        if (!inCluster) {
            anchor = p
            anchorDist = distanceM
            anchorIdx = points.size - 1
        }
        lastFix = p
        saveLive(c)
        return checkHome(p)
    }

    /**
     * Stop pakka karo. Stop ki jagah ke 150 m ke andar jo bhi GPS drift wala
     * km juda tha, sirf wo hatao (wahan tak aane ka asli rasta bacha rahe).
     */
    private fun confirmStop(a: Pt, now: Long, here: Pt) {
        var i = points.size - 1
        while (i > anchorIdx && dist(points[i - 1], here) <= SETTLE_M) i--
        var drift = 0.0
        for (k in i + 1 until points.size) drift += dist(points[k - 1], points[k])
        distanceM = max(0.0, distanceM - drift)
        while (points.size > i + 1) points.removeAt(points.size - 1)
        val center = points[i]
        val s = Stop(center.lat, center.lng, a.t, now)
        stops.add(s)
        currentStop = s
    }

    private fun checkHome(p: Pt): Boolean {
        val s = startPt ?: return false
        val d = dist(s, p)
        if (!leftStart && d > LEAVE_HOME_M) leftStart = true
        return leftStart && d <= HOME_RADIUS_M
    }

    /** Trip khatam karo aur save karo. Dobara call ho to kuch nahi karta. */
    fun finish(c: Context, auto: Boolean = false) {
        if (!tracking) return
        tracking = false
        endTime = System.currentTimeMillis()
        currentStop?.let { it.end = endTime }
        currentStop = null
        lastAutoEnded = auto
        saveTrip(c, auto)
        clearLive(c)
    }

    private fun dist(a: Pt, b: Pt) = haversine(a.lat, a.lng, b.lat, b.lng)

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

    private fun ptsJson(list: List<Pt>): JSONArray {
        val arr = JSONArray()
        for (p in list) {
            val po = JSONArray()
            po.put(p.lat); po.put(p.lng); po.put(p.t)
            arr.put(po)
        }
        return arr
    }

    private fun stopsJson(list: List<Stop>): JSONArray {
        val arr = JSONArray()
        for (s in list) {
            val so = JSONArray()
            so.put(s.lat); so.put(s.lng); so.put(s.start); so.put(s.end)
            arr.put(so)
        }
        return arr
    }

    fun parseStops(arr: JSONArray?): List<Stop> {
        val out = ArrayList<Stop>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val s = arr.getJSONArray(i)
            out.add(Stop(s.getDouble(0), s.getDouble(1), s.getLong(2), s.getLong(3)))
        }
        return out
    }

    /** Trip khatam hone par use permanent list me save karo. */
    private fun saveTrip(c: Context, auto: Boolean) {
        if (points.size < 2 && stops.isEmpty()) return
        val arr = loadArray(c)
        val o = JSONObject()
        o.put("start", startTime)
        o.put("end", endTime)
        o.put("km", distanceM / 1000.0)
        o.put("pts", ptsJson(points))
        o.put("stops", stopsJson(stops))
        o.put("auto", auto)
        arr.put(o)
        prefs(c).edit().putString("list", arr.toString()).apply()
    }

    // ===== Chalti trip ko phone me bachana (agar Android app ko band kar de) =====

    fun saveLive(c: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastLiveSave < 20_000) return
        lastLiveSave = now
        if (!tracking) return
        val o = JSONObject()
        o.put("start", startTime)
        o.put("dist", distanceM)
        o.put("pts", ptsJson(points))
        o.put("stops", stopsJson(stops))
        o.put("cur", if (currentStop != null) stops.indexOf(currentStop) else -1)
        o.put("left", leftStart)
        o.put("aDist", anchorDist)
        o.put("aIdx", anchorIdx)
        anchor?.let { o.put("anchor", ptsJson(listOf(it))) }
        startPt?.let { o.put("sp", ptsJson(listOf(it))) }
        lastFix?.let { o.put("lf", ptsJson(listOf(it))) }
        prefs(c).edit().putString("live", o.toString()).apply()
    }

    fun hasLiveTrip(c: Context) = prefs(c).getString("live", null) != null

    fun clearLive(c: Context) {
        prefs(c).edit().remove("live").apply()
    }

    private fun onePt(o: JSONObject, key: String): Pt? {
        val a = o.optJSONArray(key) ?: return null
        val p = a.getJSONArray(0)
        return Pt(p.getDouble(0), p.getDouble(1), p.getLong(2))
    }

    /** App dubara khule to adhoori trip wapas laao. true = trip mil gayi */
    fun restoreLive(c: Context): Boolean {
        val s = prefs(c).getString("live", null) ?: return false
        return try {
            val o = JSONObject(s)
            startTime = o.getLong("start")
            endTime = 0L
            distanceM = o.getDouble("dist")
            points = ArrayList()
            val pa = o.getJSONArray("pts")
            for (i in 0 until pa.length()) {
                val p = pa.getJSONArray(i)
                points.add(Pt(p.getDouble(0), p.getDouble(1), p.getLong(2)))
            }
            stops = ArrayList(parseStops(o.optJSONArray("stops")))
            val cur = o.optInt("cur", -1)
            currentStop = if (cur in stops.indices) stops[cur] else null
            leftStart = o.optBoolean("left", false)
            anchorDist = o.optDouble("aDist", distanceM)
            anchorIdx = o.optInt("aIdx", points.size - 1).coerceIn(0, maxOf(0, points.size - 1))
            anchor = onePt(o, "anchor")
            startPt = onePt(o, "sp")
            lastFix = onePt(o, "lf")
            lastAutoEnded = false
            tracking = true
            true
        } catch (e: Exception) {
            clearLive(c)
            false
        }
    }
}
