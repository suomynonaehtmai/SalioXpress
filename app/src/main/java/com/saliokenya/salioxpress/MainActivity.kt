package com.saliokenya.salioxpress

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
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saliokenya.salioxpress.ui.HomeScreen
import com.saliokenya.salioxpress.ui.HomeState
import com.saliokenya.salioxpress.ui.LoginScreen
import com.saliokenya.salioxpress.ui.PaymentsScreen
import com.saliokenya.salioxpress.ui.PaymentsState
import com.saliokenya.salioxpress.ui.SalioTheme
import com.saliokenya.salioxpress.ui.SimOption
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs

    private var signedIn by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var loginError by mutableStateOf<String?>(null)
    private var home by mutableStateOf<HomeState?>(null)

    /** Which screen is showing. Deliberately not a nav library: two screens. */
    private var showPayments by mutableStateOf(false)
    private var payments by mutableStateOf(PaymentsState())

    // Dashboard figures live here rather than in Prefs: they are a cache of the
    // server's answer, and stale money on screen is worse than none.
    private var tiles by mutableStateOf<List<Api.Tile>>(emptyList())
    private var recent by mutableStateOf<List<Api.Payment>>(emptyList())
    private var summaryLoading by mutableStateOf(false)
    private var summaryError by mutableStateOf<String?>(null)

    private val askSms = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) setForwarding(true) else toast("Without this, payments cannot be recorded.")
        refresh()
    }
    private val askPhone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast("Without phone access, all SIMs are recorded.")
        refresh()
    }
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        signedIn = prefs.signedIn
        handlePairingLink(intent)

        setContent {
            SalioTheme {
                val state = home
                if (signedIn && state != null && showPayments) {
                    PaymentsScreen(
                        s = payments,
                        onBack = { showPayments = false },
                        onRetry = { loadPayments(1, payments.unmatchedOnly) },
                        onLoadMore = { loadPayments(payments.page + 1, payments.unmatchedOnly) },
                        onFilter = { only -> loadPayments(1, only) },
                    )
                } else if (signedIn && state != null) {
                    HomeScreen(
                        s = state,
                        onToggle = ::setForwarding,
                        onGrantSms = ::explainAndRequestSms,
                        onGrantPhone = { askPhone.launch(android.Manifest.permission.READ_PHONE_STATE) },
                        onChooseSim = { slot -> prefs.simSlot = slot; refresh() },
                        onAllowBattery = ::requestBatteryExemption,
                        onSendTest = ::sendTest,
                        onSignOut = ::signOut,
                        onOpenPayments = {
                            showPayments = true
                            if (payments.payments.isEmpty()) loadPayments(1, false)
                        },
                        onRetrySummary = ::loadSummary,
                    )
                } else {
                    LoginScreen(
                        busy = busy,
                        error = loginError,
                        onSignIn = ::signIn,
                        onOpenRegister = {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(prefs.baseUrl + "/register.php")))
                        },
                    )
                }
            }
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotif.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handlePairingLink(intent)
        refresh()
    }

    /** Back from Payments returns to Home rather than leaving the app. */
    @Deprecated("Fine for two screens; revisit if navigation grows")
    override fun onBackPressed() {
        if (showPayments) showPayments = false else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // Coming back to the app is exactly when the figures are most likely to
        // be stale — a payment may have arrived while it was in the background.
        if (signedIn && !summaryLoading) loadSummary()
    }

    /* ------------------------------------------------------------- Sign in */

    private fun signIn(email: String, password: String) {
        busy = true
        loginError = null
        thread {
            when (val r = Api.login(prefs.baseUrl, email, password)) {
                is Api.Outcome.Ok -> {
                    val a = r.value
                    prefs.apiKey = a.apiKey
                    prefs.appToken = a.appToken
                    if (a.inboundUrl.isNotBlank()) prefs.url = a.inboundUrl
                    prefs.businessName = a.businessName
                    prefs.accountEmail = a.email
                    prefs.categoryLabel = a.categoryLabel
                    prefs.termMany = a.termMany
                    prefs.subscriptionState = a.subscriptionState
                    prefs.subscriptionDaysLeft = a.subscriptionDaysLeft
                    prefs.authFailed = false
                    runOnUiThread {
                        busy = false
                        signedIn = true
                        refresh()
                        // Signing in is only half the job: nothing is recorded
                        // until SMS access is granted, so ask straight away
                        // rather than leaving them on a switch they must find.
                        if (!hasSmsPermission()) explainAndRequestSms() else setForwarding(true)
                        loadSummary()
                    }
                }
                is Api.Outcome.Failed -> runOnUiThread {
                    busy = false
                    loginError = r.message
                }
            }
        }
    }

    private fun signOut() {
        prefs.signOut()
        signedIn = false
        loginError = null
        showPayments = false
        payments = PaymentsState()
        tiles = emptyList()
        recent = emptyList()
        summaryError = null
        refresh()
    }

    /* ------------------------------------------------------- Money from web */

    /**
     * A rejected token means the account was signed out elsewhere, or its
     * access was revoked. Saying "please sign in again" and clearing the
     * session beats leaving someone staring at a dashboard that will never
     * load.
     */
    private fun handleAuthLoss(failed: Api.Outcome.Failed): Boolean {
        if (failed.code != 401) return false
        runOnUiThread {
            prefs.signOut()
            signedIn = false
            loginError = failed.message
            showPayments = false
        }
        return true
    }

    private fun loadSummary() {
        val token = prefs.appToken
        if (token.isBlank()) return
        summaryLoading = true
        summaryError = null
        refresh()
        thread {
            when (val r = Api.summary(prefs.baseUrl, token)) {
                is Api.Outcome.Ok -> runOnUiThread {
                    tiles = r.value.tiles
                    recent = r.value.recent
                    // The website is the authority on these, so let its answer
                    // correct whatever the app last stored.
                    prefs.businessName = r.value.businessName
                    prefs.categoryLabel = r.value.categoryLabel
                    prefs.subscriptionState = r.value.subscriptionState
                    summaryLoading = false
                    refresh()
                }
                is Api.Outcome.Failed -> runOnUiThread {
                    summaryLoading = false
                    if (!handleAuthLoss(r)) summaryError = r.message
                    refresh()
                }
            }
        }
    }

    private fun loadPayments(page: Int, unmatchedOnly: Boolean) {
        val token = prefs.appToken
        if (token.isBlank()) return
        val first = page <= 1
        payments = payments.copy(
            loading = first,
            loadingMore = !first,
            error = null,
            unmatchedOnly = unmatchedOnly,
            // Switching filter must not leave the previous filter's rows on
            // screen while the new ones load.
            payments = if (first) emptyList() else payments.payments,
        )
        thread {
            when (val r = Api.transactions(prefs.baseUrl, token, page, unmatchedOnly)) {
                is Api.Outcome.Ok -> runOnUiThread {
                    val p = r.value
                    payments = payments.copy(
                        payments = if (first) p.payments else payments.payments + p.payments,
                        page = p.page,
                        total = p.total,
                        hasMore = p.hasMore,
                        matching = p.matching,
                        termOne = p.termOne,
                        loading = false,
                        loadingMore = false,
                        error = null,
                    )
                }
                is Api.Outcome.Failed -> runOnUiThread {
                    payments = payments.copy(loading = false, loadingMore = false, error = r.message)
                    handleAuthLoss(r)
                }
            }
        }
    }

    /** salioxpress://pair?key=…&url=… — still honoured, for links already out there. */
    private fun handlePairingLink(intent: Intent?) {
        val data: Uri = intent?.data ?: return
        if (data.scheme != "salioxpress" || data.host != "pair") return
        data.getQueryParameter("key")?.takeIf { it.isNotBlank() }?.let { prefs.apiKey = it.trim() }
        data.getQueryParameter("url")?.takeIf { it.isNotBlank() }?.let { prefs.url = it.trim() }
        signedIn = prefs.signedIn
        toast("Paired ✓ — now turn recording on.")
    }

    /* ---------------------------------------------------------- Forwarding */

    private fun setForwarding(on: Boolean) {
        if (on && !hasSmsPermission()) { explainAndRequestSms(); return }
        prefs.enabled = on
        refresh()
    }

    private fun sendTest() {
        if (prefs.apiKey.isBlank()) { toast("Sign in first."); return }
        toast("Sending test…")
        thread {
            val msg = "SXTEST0001 Confirmed. You have received Ksh1.00 from SALIO TEST 254700000000 " +
                      "on 1/1/26 at 10:00 AM. (Test message from the Salio Smart Grow app.)"
            val result = try {
                val (code, body) = ForwardWorker.post(prefs.url, prefs.apiKey, msg)
                if (code in 200..299) prefs.authFailed = false
                when {
                    code in 200..299 -> "Success — check Transactions on the website. " +
                                        "(Running the test twice shows as a duplicate, which is correct.)"
                    code == 401 -> "This device was not accepted. Sign out and sign in again."
                    else -> "Something went wrong (HTTP $code).\n$body"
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

    /* --------------------------------------------------------- Permissions */

    private fun hasSmsPermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    private fun explainAndRequestSms() {
        AlertDialog.Builder(this)
            .setTitle("Permission to read messages")
            .setMessage(
                "Salio Smart Grow needs to see incoming SMS so it can record your payment " +
                "confirmations — M-PESA and bank alerts.\n\n" +
                "Messages from anyone else are ignored completely: never read, stored or sent."
            )
            .setPositiveButton("Continue") { _, _ ->
                askSms.launch(android.Manifest.permission.RECEIVE_SMS)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun batteryExempt(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun requestBatteryExemption() {
        if (batteryExempt()) { toast("Already allowed — you're all set."); return }
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    /* -------------------------------------------------------------- State */

    private fun refresh() {
        signedIn = prefs.signedIn
        val canChooseSim = SimInfo.hasPhonePermission(this)
        val sims = if (canChooseSim) SimInfo.activeSims(this) else emptyList()
        val chosen = prefs.simSlot

        val options = buildList {
            add(SimOption(getString(R.string.sim_all), -1))
            sims.forEach { add(SimOption(it.label, it.slot)) }
        }
        val hint = when {
            !canChooseSim -> "Recording from all SIMs. To record just one, allow phone access."
            sims.size <= 1 -> "This phone has one SIM — all payments are recorded."
            chosen < 0 -> "Tip: pick one SIM to record only its M-PESA messages."
            sims.none { it.slot == chosen } ->
                "⚠ The chosen SIM isn't in the phone now — recording from all SIMs until it returns."
            else -> "Recording only the SIM ticked above."
        }

        home = HomeState(
            businessName = prefs.businessName,
            categoryLabel = prefs.categoryLabel,
            forwardingOn = prefs.enabled && hasSmsPermission(),
            hasSmsPermission = hasSmsPermission(),
            authFailed = prefs.authFailed,
            batteryExempt = batteryExempt(),
            forwardedCount = prefs.forwardedCount,
            lastForwarded = if (prefs.lastForwardedAt > 0)
                DateUtils.getRelativeTimeSpanString(prefs.lastForwardedAt).toString() else "never",
            canChooseSim = canChooseSim,
            simOptions = options,
            chosenSlot = chosen,
            simHint = hint,
            log = prefs.logLines(),
            subscriptionState = prefs.subscriptionState,
            subscriptionDaysLeft = prefs.subscriptionDaysLeft,
            tiles = tiles,
            recent = recent,
            summaryLoading = summaryLoading,
            summaryError = summaryError,
        )
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
