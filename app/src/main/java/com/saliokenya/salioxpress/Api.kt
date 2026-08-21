package com.saliokenya.salioxpress

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Talks to the Salio Smart Grow website.
 *
 * Signing in replaces the old pairing dance — copying an API key out of the
 * website, or tapping a salioxpress:// link. The app signs in with the same
 * email and password as the site and fetches its credentials itself.
 *
 * Two credentials come back and they are not interchangeable: `apiKey` only
 * authorises posting an SMS inbound, `appToken` reads the account. The server
 * refuses each where the other belongs.
 *
 * Uses HttpURLConnection like ForwardWorker so the app's
 * network_security_config (which bundles CA roots for phones with outdated
 * trust stores) applies here too.
 */
object Api {

    /* ------------------------------------------------------------- Shapes */

    data class Account(
        val businessName: String,
        val email: String,
        val apiKey: String,
        val appToken: String,
        val inboundUrl: String,
        val categoryLabel: String,
        val termMany: String,
        val subscriptionState: String,
        val subscriptionDaysLeft: Int,
    )

    data class Tile(val label: String, val value: String, val sub: String?, val warn: Boolean)

    data class Payment(
        val id: Int,
        val code: String,
        val date: String,
        val amount: Double,
        val payer: String?,
        val reference: String?,
        val customer: String?,
        val matched: Boolean,
    )

    data class Summary(
        val businessName: String,
        val categoryLabel: String,
        val termOne: String,
        val termMany: String,
        val tiles: List<Tile>,
        val recent: List<Payment>,
        val connected: Boolean,
        val receivedCount: Int,
        val subscriptionState: String,
        /** Whether this business keeps a list of people, per its category. */
        val hasCustomers: Boolean,
    )

    data class Page(
        val payments: List<Payment>,
        val page: Int,
        val total: Int,
        val hasMore: Boolean,
        val matching: Boolean,
        val termOne: String,
    )

    data class Person(
        val id: Int,
        val name: String,
        val phone: String?,
        val accountRef: String?,
        val payments: Int,
        val total: Double,
        val paidThisMonth: Double,
        /** Null when nothing is expected of them, which is not the same as zero. */
        val expected: Double?,
        val balance: Double?,
        val settled: Boolean?,
    )

    data class People(
        val people: List<Person>,
        val termOne: String,
        val termMany: String,
        val hasExpected: Boolean,
        val expectedLabel: String,
        val month: String,
    )

    data class Billing(
        val isOwner: Boolean,
        val canPay: Boolean,
        val price: Double,
        val periodDays: Int,
        val phone: String?,
        val state: String,
        val daysLeft: Int,
        val until: String?,
        val settledNow: Int,
        val history: List<BillingPayment>,
    )

    data class BillingPayment(
        val id: Int,
        val date: String,
        val amount: Double,
        val status: String,
        val method: String,
        val receipt: String?,
    )

    /** A started STK push, waiting on the payer's PIN. */
    data class PushStarted(val id: Int, val amount: Double, val message: String)

    data class PushStatus(val status: String, val detail: String, val state: String, val daysLeft: Int)

    /** Success, or a message fit to show the user. [code] is the HTTP status. */
    sealed class Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>()
        data class Failed(val message: String, val code: Int = 0) : Outcome<Nothing>()
    }

    /** 402: the subscription lapsed, so the app should offer to renew. */
    fun Outcome.Failed.needsPayment(): Boolean = code == 402

    /** 401: the stored token is no longer good, so the app should sign in again. */
    fun Outcome.Failed.needsSignIn(): Boolean = code == 401

    /* ------------------------------------------------------------ Plumbing */

    private const val TIMEOUT = 20000

    private sealed class Raw {
        data class Body(val code: Int, val json: JSONObject?) : Raw()
        data class Unreachable(val message: String) : Raw()
    }

    /**
     * One request, with reaching the server and understanding its answer kept
     * strictly apart. A reply we cannot parse is emphatically not "no
     * internet": saying so sends people to check a connection that was never
     * the problem — which is exactly what a missing endpoint looked like
     * before this was separated.
     */
    private fun request(url: String, token: String?, body: JSONObject?): Raw {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return Raw.Unreachable("That web address doesn't look right: ${e.message}")
        }
        val code: Int
        val text: String
        try {
            conn.requestMethod = if (body == null) "GET" else "POST"
            conn.connectTimeout = TIMEOUT
            conn.readTimeout = TIMEOUT
            conn.setRequestProperty("Accept", "application/json")
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            code = conn.responseCode
            text = (if (code < 400) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
        } catch (e: Exception) {
            return Raw.Unreachable("No internet connection, or the server could not be reached.")
        } finally {
            conn.disconnect()
        }
        return Raw.Body(code, runCatching { JSONObject(text) }.getOrNull())
    }

    /** Turns a raw reply into either the parsed value or a message to show. */
    private fun <T> handle(raw: Raw, parse: (JSONObject) -> T): Outcome<T> = when (raw) {
        is Raw.Unreachable -> Outcome.Failed(raw.message)
        is Raw.Body -> {
            if (raw.code in 200..299) {
                // A 200 that isn't JSON means we reached something other than
                // the endpoint — a hosting front controller serving the website
                // for an unknown path, a captive portal, a stale deployment.
                val j = raw.json
                if (j == null) {
                    Outcome.Failed(
                        "The server answered, but not in the way this app expects. " +
                        "The app may need updating, or the web address may be wrong."
                    )
                } else {
                    runCatching { Outcome.Ok(parse(j)) }.getOrElse {
                        Outcome.Failed("The server sent something this app could not read.")
                    }
                }
            } else {
                // The server's own message is written for the user.
                val msg = raw.json?.optString("error")?.takeIf { it.isNotBlank() }
                Outcome.Failed(msg ?: "Something went wrong (error ${raw.code}).", raw.code)
            }
        }
    }

    private fun payments(arr: JSONArray?): List<Payment> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { i ->
            val p = arr.getJSONObject(i)
            Payment(
                id = p.optInt("id"),
                code = p.optString("code"),
                date = p.optString("date"),
                amount = p.optDouble("amount", 0.0),
                payer = p.optString("payer").takeIf { it.isNotBlank() && it != "null" },
                reference = p.optString("reference").takeIf { it.isNotBlank() && it != "null" },
                customer = p.optString("customer").takeIf { it.isNotBlank() && it != "null" },
                matched = p.optBoolean("matched"),
            )
        }
    }

    /* --------------------------------------------------------------- Calls */

    fun login(baseUrl: String, email: String, password: String): Outcome<Account> {
        val body = JSONObject().put("email", email).put("password", password)
        return handle(request("$baseUrl/api_login.php", null, body)) { j ->
            val sub = j.optJSONObject("subscription")
            Account(
                businessName = j.optString("business_name"),
                email = j.optString("email"),
                apiKey = j.optString("api_key"),
                appToken = j.optString("app_token"),
                inboundUrl = j.optString("inbound_url", Prefs.DEFAULT_URL),
                categoryLabel = j.optString("category_label"),
                termMany = j.optString("term_many", "Customers"),
                subscriptionState = sub?.optString("state") ?: "",
                // days_left is null for the owner account, which never expires.
                subscriptionDaysLeft = sub?.optInt("days_left", -1) ?: -1,
            )
        }
    }

    fun summary(baseUrl: String, token: String): Outcome<Summary> =
        handle(request("$baseUrl/api_summary.php", token, null)) { j ->
            val tiles = j.optJSONArray("tiles")
            Summary(
                businessName = j.optString("business_name"),
                categoryLabel = j.optString("category_label"),
                termOne = j.optString("term_one", "Customer"),
                termMany = j.optString("term_many", "Customers"),
                tiles = (0 until (tiles?.length() ?: 0)).map { i ->
                    val t = tiles!!.getJSONObject(i)
                    Tile(
                        label = t.optString("label"),
                        value = t.optString("value"),
                        sub = t.optString("sub").takeIf { it.isNotBlank() && it != "null" },
                        warn = t.optBoolean("warn"),
                    )
                },
                recent = payments(j.optJSONArray("recent")),
                connected = j.optJSONObject("automation")?.optBoolean("connected") ?: false,
                receivedCount = j.optJSONObject("automation")?.optInt("received") ?: 0,
                subscriptionState = j.optJSONObject("subscription")?.optString("state") ?: "",
                hasCustomers = j.optJSONObject("modules")?.optBoolean("customers") ?: false,
            )
        }

    /* -------------------------------------------------------------- People */

    fun people(baseUrl: String, token: String): Outcome<People> =
        handle(request("$baseUrl/api_customers.php", token, null)) { j ->
            val arr = j.optJSONArray("people")
            People(
                people = (0 until (arr?.length() ?: 0)).map { i ->
                    val p = arr!!.getJSONObject(i)
                    Person(
                        id = p.optInt("id"),
                        name = p.optString("name"),
                        phone = p.optString("phone").takeIf { it.isNotBlank() && it != "null" },
                        accountRef = p.optString("account_ref").takeIf { it.isNotBlank() && it != "null" },
                        payments = p.optInt("payments"),
                        total = p.optDouble("total", 0.0),
                        paidThisMonth = p.optDouble("paid_this_month", 0.0),
                        // isNull matters: absent means "nothing expected", which
                        // must not collapse into an expectation of zero.
                        expected = if (p.isNull("expected")) null else p.optDouble("expected"),
                        balance = if (p.isNull("balance")) null else p.optDouble("balance"),
                        settled = if (p.isNull("settled")) null else p.optBoolean("settled"),
                    )
                },
                termOne = j.optString("term_one", "Customer"),
                termMany = j.optString("term_many", "Customers"),
                hasExpected = j.optBoolean("has_expected"),
                expectedLabel = j.optString("expected_label", "Expected"),
                month = j.optString("month"),
            )
        }

    fun savePerson(
        baseUrl: String, token: String,
        id: Int, name: String, phone: String, accountRef: String,
    ): Outcome<Int> {
        val body = JSONObject()
            .put("action", "save").put("id", id)
            .put("name", name).put("phone", phone).put("account_ref", accountRef)
        return handle(request("$baseUrl/api_customers.php", token, body)) { it.optInt("id") }
    }

    fun setExpected(baseUrl: String, token: String, customerId: Int, amount: Double): Outcome<Unit> {
        val body = JSONObject()
            .put("action", "expect").put("customer_id", customerId).put("amount", amount)
        return handle(request("$baseUrl/api_customers.php", token, body)) { }
    }

    fun deletePerson(baseUrl: String, token: String, id: Int): Outcome<Unit> {
        val body = JSONObject().put("action", "delete").put("id", id)
        return handle(request("$baseUrl/api_customers.php", token, body)) { }
    }

    /* ------------------------------------------------------------- Billing */

    fun billing(baseUrl: String, token: String): Outcome<Billing> =
        handle(request("$baseUrl/api_billing.php", token, null)) { j ->
            val sub = j.optJSONObject("subscription")
            val arr = j.optJSONArray("history")
            Billing(
                isOwner = j.optBoolean("is_owner"),
                canPay = j.optBoolean("can_pay"),
                price = j.optDouble("price", 0.0),
                periodDays = j.optInt("period_days", 30),
                phone = j.optString("phone").takeIf { it.isNotBlank() && it != "null" },
                state = sub?.optString("state") ?: "",
                daysLeft = if (sub == null || sub.isNull("days_left")) -1 else sub.optInt("days_left"),
                until = sub?.optString("until")?.takeIf { it.isNotBlank() && it != "null" },
                settledNow = j.optInt("settled_now"),
                history = (0 until (arr?.length() ?: 0)).map { i ->
                    val p = arr!!.getJSONObject(i)
                    BillingPayment(
                        id = p.optInt("id"),
                        date = p.optString("date"),
                        amount = p.optDouble("amount", 0.0),
                        status = p.optString("status"),
                        method = p.optString("method"),
                        receipt = p.optString("receipt").takeIf { it.isNotBlank() && it != "null" },
                    )
                },
            )
        }

    fun startPush(baseUrl: String, token: String, phone: String, months: Int): Outcome<PushStarted> {
        val body = JSONObject().put("action", "pay").put("phone", phone).put("months", months)
        return handle(request("$baseUrl/api_billing.php", token, body)) { j ->
            PushStarted(j.optInt("id"), j.optDouble("amount", 0.0), j.optString("message"))
        }
    }

    /** [deep] additionally asks Safaricom, for when the callback never arrives. */
    fun checkPush(baseUrl: String, token: String, id: Int, deep: Boolean): Outcome<PushStatus> {
        val body = JSONObject().put("action", "check").put("id", id).put("deep", deep)
        return handle(request("$baseUrl/api_billing.php", token, body)) { j ->
            val sub = j.optJSONObject("subscription")
            PushStatus(
                status = j.optString("status"),
                detail = j.optString("detail"),
                state = sub?.optString("state") ?: "",
                daysLeft = if (sub == null || sub.isNull("days_left")) -1 else sub.optInt("days_left"),
            )
        }
    }

    fun transactions(baseUrl: String, token: String, page: Int, unmatchedOnly: Boolean): Outcome<Page> {
        val url = "$baseUrl/api_transactions.php?page=$page" +
                  if (unmatchedOnly) "&filter=unmatched" else ""
        return handle(request(url, token, null)) { j ->
            Page(
                payments = payments(j.optJSONArray("payments")),
                page = j.optInt("page", 1),
                total = j.optInt("total"),
                hasMore = j.optBoolean("has_more"),
                matching = j.optBoolean("matching"),
                termOne = j.optString("term_one", "Customer"),
            )
        }
    }
}
