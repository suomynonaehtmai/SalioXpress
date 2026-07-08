package com.saliokenya.salioxpress

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val permissionRequest = 41

    private lateinit var status: TextView
    private lateinit var toggle: Switch
    private lateinit var urlField: EditText
    private lateinit var keyField: EditText
    private lateinit var sendersField: EditText
    private lateinit var logView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        status = findViewById(R.id.status)
        toggle = findViewById(R.id.toggle)
        urlField = findViewById(R.id.url)
        keyField = findViewById(R.id.key)
        sendersField = findViewById(R.id.senders)
        logView = findViewById(R.id.log)

        urlField.setText(prefs.url)
        keyField.setText(prefs.apiKey)
        sendersField.setText(prefs.senders)

        findViewById<Button>(R.id.save).setOnClickListener { save(); toast("Saved.") }
        findViewById<Button>(R.id.test).setOnClickListener { save(); sendTest() }
        findViewById<Button>(R.id.battery).setOnClickListener { requestBatteryExemption() }

        toggle.setOnCheckedChangeListener { _, on ->
            if (on && !hasSmsPermission()) {
                toggle.isChecked = false
                explainAndRequestPermission()
                return@setOnCheckedChangeListener
            }
            if (on && prefs.apiKey.isBlank() && keyField.text.isBlank()) {
                toggle.isChecked = false
                toast("Paste your API key first — copy it from saliokenya.com → Import → Automatic import.")
                return@setOnCheckedChangeListener
            }
            save()
            prefs.enabled = on
            refresh()
        }

        handlePairingLink(intent)
        maybeAskNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePairingLink(intent)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** salioxpress://pair?key=…&url=… — one tap from saliokenya.com. */
    private fun handlePairingLink(intent: Intent?) {
        val data: Uri = intent?.data ?: return
        if (data.scheme != "salioxpress" || data.host != "pair") return
        data.getQueryParameter("key")?.takeIf { it.isNotBlank() }?.let {
            prefs.apiKey = it.trim()
            keyField.setText(prefs.apiKey)
        }
        data.getQueryParameter("url")?.takeIf { it.isNotBlank() }?.let {
            prefs.url = it.trim()
            urlField.setText(prefs.url)
        }
        toast("Paired with Salio Kenya ✓ — now turn forwarding on.")
    }

    private fun save() {
        prefs.url = urlField.text.toString().ifBlank { Prefs.DEFAULT_URL }
        prefs.apiKey = keyField.text.toString()
        prefs.senders = sendersField.text.toString().ifBlank { Prefs.DEFAULT_SENDERS }
    }

    private fun sendTest() {
        if (prefs.apiKey.isBlank()) { toast("Paste your API key first."); return }
        toast("Sending test…")
        thread {
            val msg = "SXTEST0001 Confirmed. You have received Ksh1.00 from SALIOXPRESS TEST 254700000000 " +
                      "on 1/1/26 at 10:00 AM. (Test message from the SalioXpress app.)"
            val result = try {
                val (code, body) = ForwardWorker.post(prefs.url, prefs.apiKey, msg)
                if (code in 200..299) prefs.authFailed = false
                "HTTP $code\n$body\n\n" + when {
                    code in 200..299 -> "Success! Check saliokenya.com → Transactions. (A repeat test shows as duplicate — that is correct.)"
                    code == 401 -> "The API key was not accepted. Copy it again from saliokenya.com."
                    else -> "Something went wrong — check the URL and your internet connection."
                }
            } catch (e: Exception) {
                "Could not reach the server: ${e.message}"
            }
            runOnUiThread {
                AlertDialog.Builder(this).setTitle("Test result").setMessage(result)
                    .setPositiveButton("OK", null).show()
                refresh()
            }
        }
    }

    private fun hasSmsPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun explainAndRequestPermission() {
        AlertDialog.Builder(this)
            .setTitle("SMS permission")
            .setMessage(
                "SalioXpress needs permission to see incoming SMS so it can forward your " +
                "payment confirmations (M-PESA and bank alerts) to Salio Kenya.\n\n" +
                "Messages from any other sender are ignored completely — never read, stored or sent."
            )
            .setPositiveButton("Continue") { _, _ ->
                requestPermissions(arrayOf(android.Manifest.permission.RECEIVE_SMS), permissionRequest)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        if (code == permissionRequest && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            toggle.isChecked = true
        }
    }

    private fun maybeAskNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 42)
    }

    private fun requestBatteryExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) { toast("Already allowed — you're all set."); return }
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    private fun refresh() {
        toggle.isChecked = prefs.enabled && hasSmsPermission()
        val state = when {
            prefs.authFailed -> "⚠ Paused — the server rejected your API key. Copy a fresh one from saliokenya.com."
            !prefs.enabled -> "Forwarding is OFF."
            !hasSmsPermission() -> "⚠ SMS permission missing — tap the switch to grant it."
            else -> "Forwarding is ON."
        }
        val last = if (prefs.lastForwardedAt > 0)
            DateUtils.getRelativeTimeSpanString(prefs.lastForwardedAt).toString() else "never"
        status.text = "$state\nPayments forwarded: ${prefs.forwardedCount} · last: $last"
        val lines = prefs.logLines()
        logView.text = if (lines.isEmpty()) "No activity yet." else lines.joinToString("\n")
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
