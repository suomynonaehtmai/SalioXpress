package com.saliokenya.salioxpress.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saliokenya.salioxpress.Api

data class PaymentsState(
    val payments: List<Api.Payment> = emptyList(),
    /** Page currently held, so load-more knows what to ask for next. */
    val page: Int = 1,
    val total: Int = 0,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    /** Whether this business matches payments to people at all. */
    val matching: Boolean = true,
    val termOne: String = "Customer",
    val unmatchedOnly: Boolean = false,
)

@Composable
fun PaymentsScreen(
    s: PaymentsState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onFilter: (Boolean) -> Unit,
) {
    val listState = rememberLazyListState()

    // Fetch the next page as the end comes into view, rather than making people
    // hunt for a button. Guarded on hasMore so a finished list stays still.
    val atEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(atEnd, s.hasMore, s.loadingMore, s.loading) {
        if (atEnd && s.hasMore && !s.loadingMore && !s.loading) onLoadMore()
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().background(GreenDark).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("‹ Back", color = Color.White, fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
            Text("Payments", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (s.total > 0) {
                Text("${s.total}", color = Color.White.copy(alpha = 0.75f), fontSize = 14.sp)
                Spacer(Modifier.width(12.dp))
            }
        }

        // Matching only exists where a customer list does, so businesses that
        // keep none are never offered a filter that would always be empty.
        if (s.matching) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                FilterChip(
                    selected = !s.unmatchedOnly,
                    onClick = { onFilter(false) },
                    label = { Text("All") },
                )
                Spacer(Modifier.width(8.dp))
                FilterChip(
                    selected = s.unmatchedOnly,
                    onClick = { onFilter(true) },
                    label = { Text("Unmatched") },
                )
            }
        }

        when {
            s.loading && s.payments.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(color = Green)
            }

            s.error != null && s.payments.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(s.error, fontSize = 14.sp, color = Ink)
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = Green),
                    ) { Text("Try again") }
                }
            }

            s.payments.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(
                    if (s.unmatchedOnly) "Nothing unmatched — everything is accounted for."
                    else "No payments yet. They appear here by themselves as they arrive.",
                    fontSize = 14.sp, color = Muted,
                    modifier = Modifier.padding(32.dp),
                )
            }

            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(s.payments, key = { it.id }) { p -> PaymentRow(p, s.matching, s.termOne) }
                if (s.loadingMore) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(18.dp), Alignment.Center) {
                            CircularProgressIndicator(color = Green, strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp))
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun PaymentRow(p: Api.Payment, matching: Boolean, termOne: String) {
    Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(p.payer ?: "Unknown payer",
                    fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(Fmt.dateTime(p.date), fontSize = 12.sp, color = Muted)
            }
            Text(Fmt.money(p.amount),
                fontSize = 15.sp, fontWeight = FontWeight.Bold, color = GreenDark)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.code, fontSize = 11.sp, color = Muted)
            if (p.reference != null) {
                Spacer(Modifier.width(8.dp))
                Text("· ${p.reference}", fontSize = 11.sp, color = Muted)
            }
            Spacer(Modifier.weight(1f))
            if (matching) {
                if (p.customer != null) {
                    Badge(p.customer, GreenPale, GreenDark)
                } else {
                    // Only a shortcoming where the business tracks people; said
                    // plainly rather than dressed up as an error.
                    Badge("No $termOne", AmberPale, Amber)
                }
            }
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
private fun Badge(text: String, bg: Color, fg: Color) {
    Surface(color = bg, shape = MaterialTheme.shapes.small) {
        Text(text, fontSize = 11.sp, color = fg, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}
