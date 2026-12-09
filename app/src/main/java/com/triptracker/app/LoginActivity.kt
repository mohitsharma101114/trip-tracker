package com.triptracker.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

/**
 * First time:   email -> OTP sent to that email -> create PIN.
 * Next times:   email -> PIN (no OTP).
 * Forgot PIN:   OTP to the email -> create a new PIN.
 * The user stays logged in until they tap Logout.
 */
class LoginActivity : AppCompatActivity() {

    private enum class Step { EMAIL, OTP, PIN_ENTER, PIN_CREATE }

    private var step = Step.EMAIL
    private var email = ""
    private var verifyToken = ""
    private var resetPin = false
    private var forgotFlow = false

    private lateinit var titleView: TextView
    private lateinit var subtitle: TextView
    private lateinit var emailBox: EditText
    private lateinit var otpBox: EditText
    private lateinit var pinBox: EditText
    private lateinit var pin2Box: EditText
    private lateinit var error: TextView
    private lateinit var action: Button
    private lateinit var progress: ProgressBar
    private lateinit var link: TextView
    private lateinit var back: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        titleView = findViewById(R.id.title)
        subtitle = findViewById(R.id.subtitle)
        emailBox = findViewById(R.id.email)
        otpBox = findViewById(R.id.otp)
        pinBox = findViewById(R.id.pin)
        pin2Box = findViewById(R.id.pin2)
        error = findViewById(R.id.error)
        action = findViewById(R.id.action)
        progress = findViewById(R.id.progress)
        link = findViewById(R.id.link)
        back = findViewById(R.id.back)

        action.setOnClickListener { onAction() }
        link.setOnClickListener { onLink() }
        back.setOnClickListener { show(Step.EMAIL) }

        show(Step.EMAIL)
        if (!Api.configured) {
            showError("Server is not set up yet. Add the SHEET_API_URL secret on GitHub and rebuild.")
            action.isEnabled = false
        }
    }

    private fun show(s: Step) {
        step = s
        error.visibility = View.GONE
        emailBox.visibility = if (s == Step.EMAIL) View.VISIBLE else View.GONE
        otpBox.visibility = if (s == Step.OTP) View.VISIBLE else View.GONE
        pinBox.visibility = if (s == Step.PIN_ENTER || s == Step.PIN_CREATE) View.VISIBLE else View.GONE
        pin2Box.visibility = if (s == Step.PIN_CREATE) View.VISIBLE else View.GONE
        back.visibility = if (s == Step.EMAIL) View.GONE else View.VISIBLE
        link.visibility = if (s == Step.OTP || s == Step.PIN_ENTER) View.VISIBLE else View.GONE
        when (s) {
            Step.EMAIL -> {
                titleView.text = "Log in with your email"
                subtitle.text = "Enter your email to log in or sign up."
                action.text = "Continue"
            }
            Step.OTP -> {
                titleView.text = "Enter the OTP"
                subtitle.text = "We sent a 6-digit code to\n$email\n(check Spam too)"
                action.text = "Verify OTP"
                link.text = "Resend OTP"
                otpBox.setText("")
                otpBox.requestFocus()
            }
            Step.PIN_ENTER -> {
                titleView.text = "Enter your PIN"
                subtitle.text = email
                action.text = "Log in"
                link.text = "Forgot PIN? Create a new one"
                pinBox.setText("")
                pinBox.requestFocus()
            }
            Step.PIN_CREATE -> {
                titleView.text = if (resetPin) "Create a new PIN" else "Create your PIN"
                subtitle.text = "Choose a 4-digit PIN for $email"
                action.text = "Save PIN & log in"
                pinBox.setText("")
                pin2Box.setText("")
                pinBox.requestFocus()
            }
        }
    }

    private fun onAction() {
        when (step) {
            Step.EMAIL -> {
                val e = emailBox.text.toString().trim().lowercase()
                if (!android.util.Patterns.EMAIL_ADDRESS.matcher(e).matches()) {
                    showError("Please enter a valid email address"); return
                }
                email = e
                forgotFlow = false
                request({ Api.checkEmail(email) }) { r ->
                    if (r.optBoolean("registered")) {
                        show(Step.PIN_ENTER)              // returning user: PIN only
                    } else {
                        request({ Api.requestOtp(email) }) { show(Step.OTP) }   // new user: OTP first
                    }
                }
            }
            Step.OTP -> {
                val otp = otpBox.text.toString().trim()
                if (otp.length != 6) { showError("Enter the 6-digit code"); return }
                request({ Api.verifyOtp(email, otp) }) { r ->
                    verifyToken = r.optString("verifyToken")
                    resetPin = forgotFlow
                    show(Step.PIN_CREATE)
                }
            }
            Step.PIN_ENTER -> {
                val pin = pinBox.text.toString()
                if (pin.length != 4) { showError("PIN must be 4 digits"); return }
                request({ Api.loginPin(email, pin) }) { r -> loggedIn(r) }
            }
            Step.PIN_CREATE -> {
                val pin = pinBox.text.toString()
                if (pin.length != 4) { showError("PIN must be 4 digits"); return }
                if (pin != pin2Box.text.toString()) { showError("PINs do not match"); return }
                request({ Api.pin(verifyToken, pin, reset = resetPin) }) { r -> loggedIn(r) }
            }
        }
    }

    private fun onLink() {
        when (step) {
            Step.OTP -> request({ Api.requestOtp(email) }) {
                showError("A new OTP has been sent")
            }
            Step.PIN_ENTER -> {
                // Forgot PIN: verify the email with an OTP, then create a new PIN
                forgotFlow = true
                request({ Api.requestOtp(email) }) { show(Step.OTP) }
            }
            else -> {}
        }
    }

    private fun loggedIn(r: JSONObject) {
        Session.save(this, r.optString("email", email), r.getString("token"))
        Sync.start(this)   // upload trips saved before login
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    /** Runs a server call in the background, then [ok] on the main thread. */
    private fun request(work: () -> JSONObject, ok: (JSONObject) -> Unit) {
        setBusy(true)
        Thread {
            try {
                val r = work()
                runOnUiThread { setBusy(false); ok(r) }
            } catch (e: Api.ApiException) {
                runOnUiThread { setBusy(false); showError(e.message ?: "Failed") }
            } catch (e: Exception) {
                runOnUiThread { setBusy(false); showError("No internet connection. Please try again.") }
            }
        }.start()
    }

    private fun setBusy(b: Boolean) {
        progress.visibility = if (b) View.VISIBLE else View.GONE
        action.isEnabled = !b && Api.configured
        link.isEnabled = !b
    }

    private fun showError(msg: String) {
        error.text = msg
        error.visibility = View.VISIBLE
    }
}
