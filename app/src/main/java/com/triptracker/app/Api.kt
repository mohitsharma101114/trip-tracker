package com.triptracker.app

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** The logged-in user, saved on the phone. */
object Session {
    private fun prefs(c: Context) = c.getSharedPreferences("session", Context.MODE_PRIVATE)

    fun email(c: Context): String? = prefs(c).getString("email", null)
    fun token(c: Context): String? = prefs(c).getString("token", null)
    fun isLoggedIn(c: Context) = !token(c).isNullOrBlank() && !email(c).isNullOrBlank()

    fun save(c: Context, email: String, token: String) {
        prefs(c).edit().putString("email", email).putString("token", token).apply()
    }

    fun clear(c: Context) {
        prefs(c).edit().clear().apply()
    }
}

/** Talks to the Google Apps Script web app attached to the Google Sheet. */
object Api {

    class ApiException(msg: String, val authFailed: Boolean = false) : Exception(msg)

    val configured get() = BuildConfig.SHEET_API_URL.isNotBlank()

    val device: String get() = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    /** Blocking call — run it on a background thread. */
    fun call(body: JSONObject): JSONObject {
        if (!configured) throw ApiException("Server URL is not set (SHEET_API_URL secret)")
        val payload = body.toString().toByteArray(Charsets.UTF_8)

        // Apps Script answers a POST with a redirect; the result is at the redirect URL (GET).
        var conn = URL(BuildConfig.SHEET_API_URL).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 20000
        conn.readTimeout = 40000
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.outputStream.use { it.write(payload) }

        var code = conn.responseCode
        var hops = 0
        while (code in 300..399 && hops < 5) {
            val loc = conn.getHeaderField("Location") ?: break
            conn.disconnect()
            conn = URL(URL(conn.url, loc).toString()).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 20000
            conn.readTimeout = 40000
            code = conn.responseCode
            hops++
        }
        if (code != 200) throw ApiException("Server error (HTTP $code)")
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val json = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw ApiException("Unexpected server reply. Check the web app deployment (access: Anyone).")
        }
        if (!json.optBoolean("ok", false)) {
            throw ApiException(
                json.optString("error", "Request failed"),
                authFailed = json.has("auth") && !json.optBoolean("auth", true)
            )
        }
        return json
    }

    fun requestOtp(email: String) =
        call(JSONObject().put("action", "requestOtp").put("email", email))

    fun verifyOtp(email: String, otp: String) =
        call(JSONObject().put("action", "verifyOtp").put("email", email).put("otp", otp))

    fun pin(verifyToken: String, pin: String, reset: Boolean) =
        call(
            JSONObject().put("action", "pin").put("verifyToken", verifyToken)
                .put("pin", pin).put("reset", reset).put("device", device)
        )

    fun checkEmail(email: String) =
        call(JSONObject().put("action", "checkEmail").put("email", email))

    fun loginPin(email: String, pin: String) =
        call(JSONObject().put("action", "loginPin").put("email", email)
            .put("pin", pin).put("device", device))

    fun uploadTrip(token: String, trip: JSONObject) =
        call(JSONObject().put("action", "uploadTrip").put("token", token)
            .put("trip", trip).put("device", device))
}

/** Uploads finished trips to the Google Sheet. Trips not uploaded yet are retried later. */
object Sync {
    @Volatile private var running = false

    /** Starts a background upload of every trip not yet in the sheet. */
    fun start(c: Context, onDone: ((uploaded: Int, error: String?) -> Unit)? = null) {
        val ctx = c.applicationContext
        if (running || !Api.configured || !Session.isLoggedIn(ctx)) return
        running = true
        Thread {
            var uploaded = 0
            var error: String? = null
            try {
                uploaded = syncNow(ctx)
            } catch (e: Api.ApiException) {
                error = e.message
                if (e.authFailed) Session.clear(ctx)
            } catch (e: Exception) {
                error = "No internet — will retry later"
            } finally {
                running = false
            }
            onDone?.invoke(uploaded, error)
        }.start()
    }

    private fun syncNow(c: Context): Int {
        val email = Session.email(c) ?: return 0
        val token = Session.token(c) ?: return 0
        var count = 0
        val arr = TripStore.loadArray(c)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optBoolean("synced", false)) continue
            val owner = o.optString("email", "")
            if (owner.isNotEmpty() && owner != email) continue   // someone else's trip on this phone
            Api.uploadTrip(token, toUpload(o))
            TripStore.markSynced(c, o.getLong("start"), email)
            count++
        }
        return count
    }

    private fun toUpload(o: JSONObject): JSONObject {
        val t = JSONObject()
        t.put("start", o.getLong("start"))
        t.put("end", o.getLong("end"))
        t.put("km", o.optDouble("km", 0.0))
        t.put("auto", o.optBoolean("auto", false))
        t.put("stops", o.optJSONArray("stops") ?: JSONArray())
        val pts = o.optJSONArray("pts")
        if (pts != null && pts.length() > 0) {
            val f = pts.getJSONArray(0)
            val l = pts.getJSONArray(pts.length() - 1)
            t.put("startLat", f.getDouble(0)).put("startLng", f.getDouble(1))
            t.put("endLat", l.getDouble(0)).put("endLng", l.getDouble(1))
        }
        return t
    }
}
