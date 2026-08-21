package com.saliokenya.salioxpress.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saliokenya.salioxpress.Api

data class BillingState(
    val loading: Boolean = false,
    val error: String? = null,
    val isOwner: Boolean = false,
    val canPay: Boolean = false,
    val price: Double = 0.0,
    val periodDays: Int = 30,
    val phone: String = "",
    val state: String = "",
    val daysLeft: Int = -1,
    val history: List<Api.BillingPayment> = emptyList(),
    /** A push in flight: id being watched, and what has come back so far. */
    val paying: Boolean = false,
    val watchMessage: String? = null,
    val watchStatus: String? = null,
    val watchDetail: String? = null,
)

@Composable
fun BillingScreen(
    s: BillingState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPay: (phone: String, months: Int) -> Unit,
    onDismissWatch: () -> Unit,
) {
    var phone by rememberSaveable(s.phone) { mutableStateOf(s.phone) }
    var months by rememberSaveable { mutableStateOf(1) }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().background(GreenDark).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("‹ Back", color = Color.White, fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
            Text("Subscription", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }

        if (s.loading && s.state.isBlank()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Green) }
            return@Column
        }

        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {

            StateCard(s)

            if (s.isOwner) {
                Spacer(Modifier.height(12.dp))
                Section("Owner account") {
                    Text("This account does not need a subscription.", fontSize = 13.sp, color = Muted)
                }
            } else {
                Spacer(Modifier.height(12.dp))
                Section("Pay with M-PESA") {
                    Text("We send a request to your phone — just enter your M-PESA PIN.",
                        fontSize = 13.sp, color = Muted)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = phone, onValueChange = { phone = it },
                        label = { Text("Safaricom number") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("How long", fontSize = 12.sp, color = Muted)
                    Spacer(Modifier.height(4.dp))
                    Row {
                        listOf(1, 3, 6).forEach { m ->
                            FilterChip(
                                selected = months == m,
                                onClick = { months = m },
                                label = { Text("$m mo · ${Fmt.money(s.price * m)}") },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = { onPay(phone.trim(), months) },
                        enabled = s.canPay && !s.paying && phone.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = Green),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (s.paying) "Sending…" else "Send payment request", fontWeight = FontWeight.Bold) }

                    if (!s.canPay) {
                        Spacer(Modifier.height(8.dp))
                        Text("Payment is not available yet — please contact us.",
                            fontSize = 12.sp, color = Muted)
                    }
                }
            }

            if (s.history.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Section("Payment history") {
                    s.history.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(Fmt.dateTime(p.date), fontSize = 13.sp, color = Ink)
                                Text(p.method + (p.receipt?.let { " · $it" } ?: ""),
                                    fontSize = 11.sp, color = Muted)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(Fmt.money(p.amount), fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold, color = Ink)
                                Text(
                                    p.status,
                                    fontSize = 11.sp,
                                    color = when (p.status) {
                                        "paid" -> GreenDark
                                        "failed" -> Red
                                        else -> Amber
                                    },
                                )
                            }
                        }
                        HorizontalDivider(color = Line)
                    }
                }
            }

            if (s.error != null) {
                Spacer(Modifier.height(12.dp))
                Section("Something went wrong") {
                    Text(s.error, fontSize = 13.sp, color = Ink)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = onRetry) { Text("Try again") }
                }
            }

            Spacer(Modifier.height(28.dp))
        }
    }

    // A push in flight owns the screen: the person is holding their phone
    // waiting for a PIN prompt, and needs to be told what happened.
    if (s.watchStatus != null || s.watchMessage != null) {
        AlertDialog(
            onDismissRequest = { if (s.watchStatus != "pending") onDismissWatch() },
            title = {
                Text(
                    when (s.watchStatus) {
                        "paid" -> "Payment received"
                        "failed" -> "Payment not completed"
                        else -> "Check your phone"
                    }
                )
            },
            text = {
                Column {
                    Text(
                        when (s.watchStatus) {
                            "paid" -> "Your access has been extended. Thank you."
                            "failed" -> s.watchDetail?.takeIf { it.isNotBlank() }
                                ?: "The payment was not completed. You can try again."
                            else -> s.watchMessage ?: "Enter your M-PESA PIN to complete the payment."
                        },
                        fontSize = 14.sp, color = Ink,
                    )
                    if (s.watchStatus == null || s.watchStatus == "pending") {
                        Spacer(Modifier.height(14.dp))
                        LinearProgressIndicator(
                            color = Green,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("Keep this open until it confirms.", fontSize = 12.sp, color = Muted)
                    }
                }
            },
            confirmButton = {
                if (s.watchStatus != null && s.watchStatus != "pending") {
                    TextButton(onClick = onDismissWatch) { Text("OK", color = Green) }
                }
            },
        )
    }
}

@Composable
private fun StateCard(s: BillingState) {
    val expired = s.state == "expired"
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (expired) Color(0xFFFBEAEA) else GreenPale
        ),
        elevation = CardDefaults.cardElevation(0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(
                when (s.state) {
                    "trial" -> "Free trial"
                    "active" -> "Active"
                    "expired" -> "Ended"
                    else -> "Subscription"
                },
                fontSize = 18.sp, fontWeight = FontWeight.Bold,
                color = if (expired) Red else GreenDark,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    s.isOwner -> "No subscription needed."
                    expired -> "Pay to see your payments again. Nothing has been deleted."
                    s.daysLeft >= 0 -> "${s.daysLeft} day${if (s.daysLeft == 1) "" else "s"} remaining."
                    else -> ""
                },
                fontSize = 13.sp, color = Ink,
            )
            if (!s.isOwner && s.price > 0) {
                Spacer(Modifier.height(8.dp))
                Text("${Fmt.money(s.price)} per ${s.periodDays} days",
                    fontSize = 12.sp, color = Muted)
            }
        }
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
