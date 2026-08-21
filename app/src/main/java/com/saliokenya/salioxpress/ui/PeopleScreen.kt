package com.saliokenya.salioxpress.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.foundation.text.KeyboardOptions
import com.saliokenya.salioxpress.Api

data class PeopleState(
    val people: List<Api.Person> = emptyList(),
    val termOne: String = "Customer",
    val termMany: String = "Customers",
    val hasExpected: Boolean = false,
    val expectedLabel: String = "Expected",
    val month: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val saving: Boolean = false,
)

@Composable
fun PeopleScreen(
    s: PeopleState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSave: (id: Int, name: String, phone: String, ref: String) -> Unit,
    onSetExpected: (id: Int, amount: Double) -> Unit,
    onDelete: (id: Int) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }   // person id, 0 = new
    var expecting by rememberSaveable { mutableStateOf<Int?>(null) }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(
            Modifier.fillMaxWidth().background(GreenDark).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("‹ Back", color = Color.White, fontSize = 15.sp) }
            Spacer(Modifier.width(4.dp))
            Text(s.termMany, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { editing = 0 }) {
                Text("+ Add", color = Color.White, fontSize = 15.sp)
            }
        }

        // Arrears are judged over a month, so say which one rather than leaving
        // "paid" to mean an unspecified period.
        if (s.hasExpected && s.month.isNotBlank()) {
            Text("${s.expectedLabel} · ${s.month}",
                fontSize = 12.sp, color = Muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }

        when {
            s.loading && s.people.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator(color = Green)
            }

            s.error != null && s.people.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Column(Modifier.padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(s.error, fontSize = 14.sp, color = Ink)
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = Green)) { Text("Try again") }
                }
            }

            s.people.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No ${s.termMany.lowercase()} yet.", fontSize = 15.sp, color = Ink)
                    Spacer(Modifier.height(6.dp))
                    Text("Add them with a phone number and their payments match by themselves.",
                        fontSize = 13.sp, color = Muted)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { editing = 0 },
                        colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                        Text("Add a ${s.termOne.lowercase()}")
                    }
                }
            }

            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(s.people, key = { it.id }) { p ->
                    PersonRow(
                        p = p,
                        hasExpected = s.hasExpected,
                        onEdit = { editing = p.id },
                        onExpect = { expecting = p.id },
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }

    editing?.let { id ->
        val person = s.people.firstOrNull { it.id == id }
        PersonDialog(
            termOne = s.termOne,
            person = person,
            saving = s.saving,
            onDismiss = { editing = null },
            onSave = { name, phone, ref -> onSave(id, name, phone, ref); editing = null },
            onDelete = person?.let { { onDelete(id); editing = null } },
        )
    }

    expecting?.let { id ->
        val person = s.people.firstOrNull { it.id == id } ?: return@let
        ExpectedDialog(
            person = person,
            label = s.expectedLabel,
            onDismiss = { expecting = null },
            onSave = { amount -> onSetExpected(id, amount); expecting = null },
        )
    }
}

@Composable
private fun PersonRow(p: Api.Person, hasExpected: Boolean, onEdit: () -> Unit, onExpect: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(p.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(
                    listOfNotNull(p.phone, p.accountRef).joinToString(" · ").ifBlank { "No phone saved" },
                    fontSize = 12.sp, color = Muted,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Fmt.money(p.total), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = GreenDark)
                Text("${p.payments} payment${if (p.payments == 1) "" else "s"}",
                    fontSize = 11.sp, color = Muted)
            }
        }

        if (hasExpected) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    // Absent is not zero: nothing is expected of this person, so
                    // they are neither owing nor paid up.
                    p.expected == null ->
                        Text("Nothing expected", fontSize = 12.sp, color = Muted)

                    p.settled == true -> {
                        Surface(color = GreenPale, shape = MaterialTheme.shapes.small) {
                            Text("Paid up", fontSize = 11.sp, color = GreenDark, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("${Fmt.money(p.paidThisMonth)} of ${Fmt.money(p.expected)}",
                            fontSize = 12.sp, color = Muted)
                    }

                    else -> {
                        Surface(color = AmberPale, shape = MaterialTheme.shapes.small) {
                            Text("Owing ${Fmt.money(p.balance ?: 0.0)}",
                                fontSize = 11.sp, color = Amber, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("paid ${Fmt.money(p.paidThisMonth)}", fontSize = 12.sp, color = Muted)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onExpect) { Text("Set", fontSize = 13.sp, color = Green) }
            }
        }

        Row {
            TextButton(onClick = onEdit) { Text("Edit", fontSize = 13.sp, color = Muted) }
        }
    }
    HorizontalDivider(color = Line)
}

@Composable
private fun PersonDialog(
    termOne: String,
    person: Api.Person?,
    saving: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var name by rememberSaveable(person?.id) { mutableStateOf(person?.name ?: "") }
    var phone by rememberSaveable(person?.id) { mutableStateOf(person?.phone ?: "") }
    var ref by rememberSaveable(person?.id) { mutableStateOf(person?.accountRef ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (person == null) "Add $termOne" else "Edit $termOne") },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = phone, onValueChange = { phone = it },
                    label = { Text("Phone") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(4.dp))
                Text("The phone number is what matches their payments automatically.",
                    fontSize = 11.sp, color = Muted)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ref, onValueChange = { ref = it },
                    label = { Text("Account reference (optional)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(name.trim(), phone.trim(), ref.trim()) },
                enabled = name.isNotBlank() && !saving,
            ) { Text(if (saving) "Saving…" else "Save", color = Green) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text("Delete", color = Red) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) }
            }
        },
    )
}

@Composable
private fun ExpectedDialog(
    person: Api.Person,
    label: String,
    onDismiss: () -> Unit,
    onSave: (Double) -> Unit,
) {
    var amount by rememberSaveable(person.id) {
        mutableStateOf(person.expected?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(label) },
        text = {
            Column {
                Text("What should ${person.name} pay each month?", fontSize = 14.sp, color = Ink)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Amount") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text("Leave empty, or set 0, if nothing is expected of them.",
                    fontSize = 11.sp, color = Muted)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(amount.toDoubleOrNull() ?: 0.0) }) {
                Text("Save", color = Green)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
    )
}
