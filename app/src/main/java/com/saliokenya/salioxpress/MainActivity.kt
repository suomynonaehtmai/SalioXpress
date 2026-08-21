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
import com.saliokenya.salioxpress.ui.BillingScreen
import com.saliokenya.salioxpress.ui.BillingState
import com.saliokenya.salioxpress.ui.PaymentsScreen
import com.saliokenya.salioxpress.ui.PaymentsState
import com.saliokenya.salioxpress.ui.PeopleScreen
import com.saliokenya.salioxpress.ui.PeopleState
import com.saliokenya.salioxpress.ui.SalioTheme
import com.saliokenya.salioxpress.ui.SimOption
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {

    private lateinit var prefs: Prefs

    private var signedIn by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var loginError by mutableStateOf<String?>(null)
    private var home by mutableStateOf<HomeState?>(null)

    /** Which screen is showing. A handful of screens; a nav library would be
     *  more machinery than the problem needs. */
    private enum class Screen { HOME, PAYMENTS, PEOPLE, BILLING }
    private var screen by mutableStateOf(Screen.HOME)

    private var payments by mutableStateOf(PaymentsState())
    private var people by mutableStateOf(PeopleState())
    private var billing by mutableStateOf(BillingState())
    private var watchId: Int? = null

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
                if (signedIn && state != null && screen == Screen.PAYMENTS) {
                    PaymentsScreen(
                        s = payments,
                        onBack = { screen = Screen.HOME },
                        onRetry = { loadPayments(1, payments.unmatchedOnly) },
                        onLoadMore = { loadPayments(payments.page + 1, payments.unmatchedOnly) },
                        onFilter = { only -> loadPayments(1, only) },
                    )
                } else if (signedIn && state != null && screen == Screen.PEOPLE) {
                    PeopleScreen(
                        s = people,
                        onBack = { screen = Screen.HOME },
                        onRetry = ::loadPeople,
                        onSave = ::savePerson,
                        onSetExpected = ::setExpected,
                        onDelete = ::deletePerson,
                    )
                } else if (signedIn && state != null && screen == Screen.BILLING) {
                    BillingScreen(
                        s = billing,
                        onBack = { screen = Screen.HOME },
                        onRetry = ::loadBilling,
                        onPay = ::startPush,
                        onDismissWatch = {
                            watchId = null
                            billing = billing.copy(watchStatus = null, watchMessage = null, watchDetail = null)
                            loadBilling()
                        },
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
                            screen = Screen.PAYMENTS
                            if (payments.payments.isEmpty()) loadPayments(1, false)
                        },
                        onOpenPeople = { screen = Screen.PEOPLE; loadPeople() },
                        onOpenBilling = { screen = Screen.BILLING; loadBilling() },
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

    /** Back from any inner screen returns Home rather than leaving the app. */
    @Deprecated("Fine at this size; revisit if navigation grows")
    override fun onBackPressed() {
        if (screen != Screen.HOME) screen = Screen.HOME
        else @Suppress("DEPRECATION") super.onBackPressed()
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
        screen = Screen.HOME
        payments = PaymentsState()
        people = PeopleState()
        billing = BillingState()
        watchId = null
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
            screen = Screen.HOME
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
                    prefs.hasCustomers = r.value.hasCustomers
                    prefs.termMany = r.value.termMany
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

    /* -------------------------------------------------------------- People */

    private fun loadPeople() {
        val token = prefs.appToken
        if (token.isBlank()) return
        people = people.copy(loading = true, error = null)
        thread {
            when (val r = Api.people(prefs.baseUrl, token)) {
                is Api.Outcome.Ok -> runOnUiThread {
                    people = people.copy(
                        people = r.value.people,
                        termOne = r.value.termOne,
                        termMany = r.value.termMany,
                        hasExpected = r.value.hasExpected,
                        expectedLabel = r.value.expectedLabel,
                        month = r.value.month,
                        loading = false, error = null,
                    )
                }
                is Api.Outcome.Failed -> runOnUiThread {
                    people = people.copy(loading = false, error = r.message)
                    handleAuthLoss(r)
                }
            }
        }
    }

    private fun savePerson(id: Int, name: String, phone: String, ref: String) {
        val token = prefs.appToken
        if (token.isBlank()) return
        people = people.copy(saving = true)
        thread {
            val r = Api.savePerson(prefs.baseUrl, token, id, name, phone, ref)
            runOnUiThread {
                people = people.copy(saving = false)
                if (r is Api.Outcome.Failed) { toast(r.message); handleAuthLoss(r) }
                // Reload either way: a save may have swept up existing payments,
                // which changes totals this screen shows.
                loadPeople()
                loadSummary()
            }
        }
    }

    private fun setExpected(id: Int, amount: Double) {
        val token = prefs.appToken
        if (token.isBlank()) return
        thread {
            val r = Api.setExpected(prefs.baseUrl, token, id, amount)
            runOnUiThread {
                if (r is Api.Outcome.Failed) toast(r.message)
                loadPeople()
                loadSummary()   // arrears tiles move with it
            }
        }
    }

    private fun deletePerson(id: Int) {
        val token = prefs.appToken
        if (token.isBlank()) return
        thread {
            val r = Api.deletePerson(prefs.baseUrl, token, id)
            runOnUiThread {
                if (r is Api.Outcome.Failed) toast(r.message)
                else toast("Deleted. Their payments are kept, unmatched.")
                loadPeople()
                loadSummary()
            }
        }
    }

    /* ------------------------------------------------------------- Billing */

    private fun loadBilling() {
        val token = prefs.appToken
        if (token.isBlank()) return
        billing = billing.copy(loading = true, error = null)
        thread {
            when (val r = Api.billing(prefs.baseUrl, token)) {
                is Api.Outcome.Ok -> runOnUiThread {
                    val b = r.value
                    billing = billing.copy(
                        loading = false, error = null,
                        isOwner = b.isOwner, canPay = b.canPay,
                        price = b.price, periodDays = b.periodDays,
                        phone = b.phone ?: prefs.accountEmail.let { "" },
                        state = b.state, daysLeft = b.daysLeft,
                        history = b.history,
                    )
                    prefs.subscriptionState = b.state
                    prefs.subscriptionDaysLeft = b.daysLeft
                    // A payment settled by the reconciliation sweep deserves
                    // saying out loud, or the extra days look like a glitch.
                    if (b.settledNow > 0) toast("An earlier payment has been confirmed — access extended.")
                    refresh()
                }
                is Api.Outcome.Failed -> runOnUiThread {
                    billing = billing.copy(loading = false, error = r.message)
                    handleAuthLoss(r)
                }
            }
        }
    }

    private fun startPush(phone: String, months: Int) {
        val token = prefs.appToken
        if (token.isBlank()) return
        billing = billing.copy(paying = true, watchStatus = null, watchDetail = null)
        thread {
            when (val r = Api.startPush(prefs.baseUrl, token, phone, months)) {
                is Api.Outcome.Ok -> {
                    watchId = r.value.id
                    runOnUiThread {
                        billing = billing.copy(
                            paying = false,
                            watchMessage = r.value.message,
                            watchStatus = "pending",
                        )
                    }
                    pollPush(r.value.id)
                }
                is Api.Outcome.Failed -> runOnUiThread {
                    billing = billing.copy(paying = false, error = r.message)
                    handleAuthLoss(r)
                }
            }
        }
    }

    /**
     * Watch a push until it settles. After the first half-minute we start
     * asking Safaricom directly: on a handset the result callback frequently
     * never reaches the server, and the person is holding their phone waiting
     * to be told what happened.
     */
    private fun pollPush(id: Int) {
        thread {
            var tries = 0
            while (tries < 24 && watchId == id) {
                Thread.sleep(5000)
                tries++
                val deep = tries > 6
                when (val r = Api.checkPush(prefs.baseUrl, prefs.appToken, id, deep)) {
                    is Api.Outcome.Ok -> {
                        val st = r.value
                        if (st.status == "paid" || st.status == "failed") {
                            runOnUiThread {
                                billing = billing.copy(
                                    watchStatus = st.status,
                                    watchDetail = st.detail,
                                    state = st.state,
                                    daysLeft = st.daysLeft,
                                )
                                prefs.subscriptionState = st.state
                                prefs.subscriptionDaysLeft = st.daysLeft
                                refresh()
                            }
                            return@thread
                        }
                    }
                    // A blip mid-poll is not worth abandoning the payment over.
                    is Api.Outcome.Failed -> if (r.code == 401) return@thread
                }
            }
            // Ran out of patience rather than got an answer: say so honestly
            // instead of implying the payment failed.
            if (watchId == id) runOnUiThread {
                billing = billing.copy(
                    watchStatus = "failed",
                    watchDetail = "We did not get confirmation in time. If you completed the " +
                                  "payment it will appear shortly — reopen this screen to check.",
                )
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
            // The server decides whether this business keeps a list of people;
            // once known it is remembered, so Home does not flicker on resume.
            hasCustomers = prefs.hasCustomers,
            termMany = prefs.termMany,
            tiles = tiles,
            recent = recent,
            summaryLoading = summaryLoading,
            summaryError = summaryError,
        )
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
