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
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val reqSms = 41
    private val reqNotif = 42
    private val reqPhone = 43

    private lateinit var status: TextView
    private lateinit var toggle: Switch
    private lateinit var urlField: EditText
    private lateinit var keyField: EditText
    private lateinit var sendersField: EditText
    private lateinit var simGroup: RadioGroup
    private lateinit var simPermissionBtn: Button
    private lateinit var simHint: TextView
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
        simGroup = findViewById(R.id.sim_group)
        simPermissionBtn = findViewById(R.id.sim_permission)
        simHint = findViewById(R.id.sim_hint)
        logView = findViewById(R.id.log)

        urlField.setText(prefs.url)
        keyField.setText(prefs.apiKey)
        sendersField.setText(prefs.senders)

        findViewById<Button>(R.id.save).setOnClickListener { save(); toast("Saved.") }
        findViewById<Button>(R.id.test).setOnClickListener { save(); sendTest() }
        findViewById<Button>(R.id.battery).setOnClickListener { requestBatteryExemption() }
        simPermissionBtn.setOnClickListener {
            requestPermissions(arrayOf(android.Manifest.permission.READ_PHONE_STATE), reqPhone)
        }

        toggle.setOnCheckedChangeListener { _, on ->
            if (on && !hasSmsPermission()) {
                toggle.isChecked = false
                explainAndRequestSms()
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

    /* ------------------------------------------------------------ SIM picker */

    private fun renderSims() {
        simGroup.setOnCheckedChangeListener(null)
        simGroup.removeAllViews()

        val chosen = prefs.simSlot
        addSimOption(getString(R.string.sim_all), slot = -1, checked = chosen < 0)

        if (SimInfo.hasPhonePermission(this)) {
            simPermissionBtn.visibility = View.GONE
            val sims = SimInfo.activeSims(this)
            for (sim in sims) addSimOption(sim.label, sim.slot, checked = chosen == sim.slot)
            simHint.text = when {
                sims.size <= 1 -> "This phone has one SIM — all payments are recorded."
                chosen < 0 -> "Tip: pick one SIM to record only its M-PESA messages."
                sims.none { it.slot == chosen } -> "⚠ The chosen SIM isn't present now — recording from all SIMs until it returns."
                else -> "Recording only the SIM ticked above."
            }
        } else {
            simPermissionBtn.visibility = View.VISIBLE
            simHint.text = "Recording from all SIMs. To record from just one, allow phone access."
        }

        simGroup.setOnCheckedChangeListener { group, checkedId ->
            val btn = group.findViewById<RadioButton>(checkedId) ?: return@setOnCheckedChangeListener
            val slot = (btn.tag as? Int) ?: -1
            prefs.simSlot = slot
            toast(if (slot < 0) "Recording from all SIMs." else "Recording from ${btn.text}.")
        }
    }

    private fun addSimOption(text: String, slot: Int, checked: Boolean) {
        val rb = RadioButton(this)
        rb.id = View.generateViewId()
        rb.text = text
        rb.tag = slot
        rb.textSize = 15f
        rb.setPadding(rb.paddingLeft, dp(6), rb.paddingRight, dp(6))
        rb.isChecked = checked
        simGroup.addView(rb)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /* ---------------------------------------------------------- Permissions */

    private fun hasSmsPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun explainAndRequestSms() {
        AlertDialog.Builder(this)
            .setTitle("SMS permission")
            .setMessage(
                "SalioXpress needs permission to see incoming SMS so it can forward your " +
                "payment confirmations (M-PESA and bank alerts) to Salio Kenya.\n\n" +
                "Messages from any other sender are ignored completely — never read, stored or sent."
            )
            .setPositiveButton("Continue") { _, _ ->
                requestPermissions(arrayOf(android.Manifest.permission.RECEIVE_SMS), reqSms)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        val granted = results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        when (code) {
            reqSms -> if (granted) toggle.isChecked = true
            reqPhone -> {
                if (!granted) toast("Without phone access, all SIMs are recorded.")
                renderSims()
            }
        }
    }

    private fun maybeAskNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), reqNotif)
    }

    private fun requestBatteryExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) { toast("Already allowed — you're all set."); return }
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    /* --------------------------------------------------------------- Status */

    private fun refresh() {
        toggle.isChecked = prefs.enabled && hasSmsPermission()
        val state = when {
            prefs.authFailed -> "⚠ Paused — the server rejected your API key. Copy a fresh one from saliokenya.com."
            !prefs.enabled -> "Forwarding is OFF."
            !hasSmsPermission() -> "⚠ SMS permission missing — tap the switch to grant it."
            else -> "✓ Forwarding is ON."
        }
        val last = if (prefs.lastForwardedAt > 0)
            DateUtils.getRelativeTimeSpanString(prefs.lastForwardedAt).toString() else "never"
        status.text = "$state\nPayments forwarded: ${prefs.forwardedCount} · last: $last"

        renderSims()

        val lines = prefs.logLines()
        logView.text = if (lines.isEmpty()) "No activity yet." else lines.joinToString("\n")
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
