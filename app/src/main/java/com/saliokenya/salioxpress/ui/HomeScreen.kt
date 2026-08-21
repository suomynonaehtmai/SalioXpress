package com.saliokenya.salioxpress.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saliokenya.salioxpress.Api

data class SimOption(val label: String, val slot: Int)

data class HomeState(
    val businessName: String,
    val categoryLabel: String,
    val forwardingOn: Boolean,
    val hasSmsPermission: Boolean,
    val authFailed: Boolean,
    val batteryExempt: Boolean,
    val forwardedCount: Int,
    val lastForwarded: String,
    val canChooseSim: Boolean,
    val simOptions: List<SimOption>,
    val chosenSlot: Int,
    val simHint: String,
    val log: List<String>,
    val subscriptionState: String,
    val subscriptionDaysLeft: Int,
    /** Dashboard figures from the website, chosen by the business's category. */
    val tiles: List<Api.Tile> = emptyList(),
    val recent: List<Api.Payment> = emptyList(),
    val summaryLoading: Boolean = false,
    val summaryError: String? = null,
    /** Whether this business keeps a list of people at all. */
    val hasCustomers: Boolean = false,
    val termMany: String = "Customers",
)

@Composable
fun HomeScreen(
    s: HomeState,
    onToggle: (Boolean) -> Unit,
    onGrantSms: () -> Unit,
    onGrantPhone: () -> Unit,
    onChooseSim: (Int) -> Unit,
    onAllowBattery: () -> Unit,
    onSendTest: () -> Unit,
    onSignOut: () -> Unit,
    onOpenPayments: () -> Unit,
    onOpenPeople: () -> Unit,
    onOpenBilling: () -> Unit,
    onRetrySummary: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState()).padding(16.dp)
    ) {
        // Who this phone is forwarding for. Getting this wrong — forwarding to
        // the wrong account — is the worst outcome, so it goes at the top.
        Text(s.businessName.ifBlank { "Salio Smart Grow" },
            fontSize = 20.sp, fontWeight = FontWeight.Bold, color = GreenDark)
        if (s.categoryLabel.isNotBlank()) {
            Text(s.categoryLabel, fontSize = 13.sp, color = Muted)
        }
        Spacer(Modifier.height(16.dp))

        StatusCard(s, onToggle)

        if (!s.hasSmsPermission) {
            Spacer(Modifier.height(12.dp))
            ActionCard(
                tone = Amber, bg = AmberPale,
                title = "Allow reading messages",
                body = "Without this the app cannot see your payment messages. Only messages " +
                       "from payment senders are ever read.",
                button = "Allow", onClick = onGrantSms,
            )
        }
        if (!s.batteryExempt) {
            Spacer(Modifier.height(12.dp))
            ActionCard(
                tone = Amber, bg = AmberPale,
                title = "Keep running in the background",
                body = "Android may stop the app to save battery, and payments would stop " +
                       "being recorded. This is the single most common reason forwarding goes quiet.",
                button = "Allow", onClick = onAllowBattery,
            )
        }
        if (s.authFailed) {
            Spacer(Modifier.height(12.dp))
            ActionCard(
                tone = Red, bg = Color(0xFFFBEAEA),
                title = "Sign in again",
                body = "The server did not accept this device. Sign out and back in to fix it.",
                button = "Sign out", onClick = onSignOut,
            )
        }

        Spacer(Modifier.height(12.dp))
        MoneySection(s, onOpenPayments, onRetrySummary)

        // Only offered where the business actually keeps a list of people —
        // a shop would land on a screen it has no use for.
        if (s.hasCustomers) {
            Spacer(Modifier.height(12.dp))
            Section(s.termMany) {
                Text("Who pays you, and what each one owes.", fontSize = 13.sp, color = Muted)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onOpenPeople, modifier = Modifier.fillMaxWidth()) {
                    Text("Open ${s.termMany.lowercase()}")
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Section("Subscription") {
            Text(
                when {
                    s.subscriptionState == "expired" -> "Your subscription has ended."
                    s.subscriptionDaysLeft in 0..7 -> "Ends in ${s.subscriptionDaysLeft} days."
                    s.subscriptionState == "trial" -> "Free trial running."
                    else -> "Active."
                },
                fontSize = 13.sp,
                color = if (s.subscriptionState == "expired") Red else Muted,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onOpenBilling, modifier = Modifier.fillMaxWidth()) {
                Text(if (s.subscriptionState == "expired") "Renew now" else "Manage subscription")
            }
        }

        Spacer(Modifier.height(12.dp))
        Section("Which SIM to record") {
            if (!s.canChooseSim) {
                Text(s.simHint, fontSize = 13.sp, color = Muted)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onGrantPhone) { Text("Choose one SIM") }
            } else {
                s.simOptions.forEach { opt ->
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = s.chosenSlot == opt.slot) { onChooseSim(opt.slot) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = s.chosenSlot == opt.slot,
                            onClick = { onChooseSim(opt.slot) },
                            colors = RadioButtonDefaults.colors(selectedColor = Green),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(opt.label, fontSize = 14.sp, color = Ink)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(s.simHint, fontSize = 12.sp, color = Muted)
            }
        }

        Spacer(Modifier.height(12.dp))
        Section("Recent activity") {
            if (s.log.isEmpty()) {
                Text("Nothing yet. Payments will appear here as they arrive.",
                    fontSize = 13.sp, color = Muted)
            } else {
                s.log.forEach {
                    Text(it, fontSize = 12.sp, color = Ink, modifier = Modifier.padding(vertical = 3.dp))
                    HorizontalDivider(color = Line)
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onSendTest, modifier = Modifier.fillMaxWidth()) {
                Text("Send a test payment")
            }
        }

        Spacer(Modifier.height(20.dp))
        TextButton(onClick = onSignOut, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Sign out", color = Muted, fontSize = 14.sp)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StatusCard(s: HomeState, onToggle: (Boolean) -> Unit) {
    val working = s.forwardingOn && s.hasSmsPermission && !s.authFailed
    Card(
        colors = CardDefaults.cardColors(containerColor = if (working) GreenPale else Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (working) "Recording payments" else "Not recording",
                        fontSize = 18.sp, fontWeight = FontWeight.Bold,
                        color = if (working) GreenDark else Muted,
                    )
                    Text(
                        if (working) "Payments appear in your account by themselves."
                        else "Turn this on to start recording payments.",
                        fontSize = 13.sp, color = Muted,
                    )
                }
                Switch(
                    checked = s.forwardingOn,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Green,
                    ),
                )
            }
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = Line)
            Spacer(Modifier.height(12.dp))
            Row {
                Stat("Payments recorded", s.forwardedCount.toString(), Modifier.weight(1f))
                Stat("Last one", s.lastForwarded, Modifier.weight(1f))
            }
            if (s.subscriptionState == "expired") {
                Spacer(Modifier.height(12.dp))
                Text("Your subscription has ended — open the website to renew.",
                    fontSize = 12.sp, color = Red)
            } else if (s.subscriptionDaysLeft in 0..7) {
                Spacer(Modifier.height(12.dp))
                Text("Subscription ends in ${s.subscriptionDaysLeft} days.",
                    fontSize = 12.sp, color = Amber)
            }
        }
    }
}

/**
 * The money itself: the same figures the website shows, chosen by the same
 * category rules, so a landlord sees arrears here exactly as they do there.
 */
@Composable
private fun MoneySection(s: HomeState, onOpenPayments: () -> Unit, onRetry: () -> Unit) {
    Section("Your money") {
        when {
            s.summaryLoading && s.tiles.isEmpty() ->
                Text("Loading…", fontSize = 13.sp, color = Muted)

            s.summaryError != null && s.tiles.isEmpty() -> {
                Text(s.summaryError, fontSize = 13.sp, color = Ink)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onRetry) { Text("Try again") }
            }

            else -> {
                // Two per row: four tiles land as a tidy square on a narrow phone.
                s.tiles.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { t ->
                            Column(Modifier.weight(1f).padding(end = 8.dp, bottom = 12.dp)) {
                                Text(t.label, fontSize = 11.sp, color = Muted)
                                Text(t.value, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                                    color = if (t.warn) Amber else Ink)
                                if (t.sub != null) Text(t.sub, fontSize = 11.sp, color = Muted)
                            }
                        }
                        // Keeps a lone tile at half width rather than stretching it.
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }

                if (s.recent.isNotEmpty()) {
                    HorizontalDivider(color = Line)
                    Spacer(Modifier.height(10.dp))
                    s.recent.take(4).forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(p.payer ?: "Unknown payer", fontSize = 13.sp, color = Ink)
                                Text(Fmt.date(p.date), fontSize = 11.sp, color = Muted)
                            }
                            Text(Fmt.money(p.amount), fontSize = 13.sp,
                                fontWeight = FontWeight.Bold, color = GreenDark)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onOpenPayments, modifier = Modifier.fillMaxWidth()) {
                    Text(if (s.recent.isEmpty()) "See payments" else "See all payments")
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, fontSize = 11.sp, color = Muted)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = GreenDark)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun ActionCard(
    tone: Color, bg: Color, title: String, body: String, button: String, onClick: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = bg),
        elevation = CardDefaults.cardElevation(0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = tone)
            Spacer(Modifier.height(4.dp))
            Text(body, fontSize = 13.sp, color = Ink)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onClick,
                colors = ButtonDefaults.buttonColors(containerColor = tone),
            ) { Text(button, fontWeight = FontWeight.Bold) }
        }
    }
}
