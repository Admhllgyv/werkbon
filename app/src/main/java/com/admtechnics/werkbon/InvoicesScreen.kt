package com.admtechnics.werkbon

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter

@Composable
fun InvoicesScreen(state: AppState, onChange: (AppState) -> Unit, title: String) {
    val ctx = LocalContext.current
    
    // Fatura Oluşturma State'leri
    var selectedProject by rememberSaveable { mutableStateOf("") }
    var selectedYear by rememberSaveable { mutableStateOf(WeekNav.year) }
    var selectedWeek by rememberSaveable { mutableStateOf(WeekNav.week) }
    
    var customerRate by remember { mutableStateOf(46.61) }
    var btwRate by rememberSaveable { mutableStateOf(0.0) } 
    var btwMenuExpanded by remember { mutableStateOf(false) }

    // Düzenleme (Dialog) State'leri
    var editingInvoice by remember { mutableStateOf<SentInvoice?>(null) }
    var editInvNumber by remember { mutableStateOf("") }
    var editCustomerName by remember { mutableStateOf("") }
    var editProjectName by remember { mutableStateOf("") }
    var editAmount by remember { mutableStateOf("") }

    val weekKey = "$selectedYear-W$selectedWeek"
    val weekData = WeekStore.load(ctx)[weekKey] ?: emptyList()
    
    val availableProjects = weekData.map { it.project }.distinct()
    val projectOptions = if (availableProjects.isEmpty()) listOf("Seçiniz") else listOf("Seçiniz") + availableProjects

    if (selectedProject.isNotEmpty() && !availableProjects.contains(selectedProject)) {
        selectedProject = ""
    }

    LaunchedEffect(selectedProject) {
        if (selectedProject.isNotEmpty()) {
            val proj = state.projects.find { "${it.code} - ${it.name}" == selectedProject }
            val customer = state.customers.find { it.name == proj?.customerName }
            customerRate = customer?.rate ?: 46.61
        } else {
            customerRate = 46.61
        }
    }

    val years = (2024..2030).toList()
    val weeks = (1..53).toList()

    val weekEntries = weekData.filter { it.project == selectedProject }
    val weekExpenses = ExpenseStore.load(ctx)[weekKey]?.filter { it.project == selectedProject } ?: emptyList()

    val totalHours = r2(weekEntries.sumOf { it.hours() })
    val totalExpenses = r2(weekExpenses.sumOf { it.amount })

    val totalLabor = r2(totalHours * customerRate)
    val subtotal = r2(totalLabor + totalExpenses)
    val btwAmount = r2(subtotal * (btwRate / 100.0))
    val grandTotal = r2(subtotal + btwAmount)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        TopHeaderCard(title)

        // 1. BÖLÜM: FATURA OLUŞTURMA
        PremiumCard {
            Title("Fatura Oluştur")
            
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    Picker("Yıl", selectedYear.toString(), years.map { it.toString() }, { selectedYear = it.toInt() }, Modifier.fillMaxWidth().padding(bottom = 8.dp))
                }
                Box(Modifier.weight(1f)) {
                    Picker("Hafta", selectedWeek.toString(), weeks.map { it.toString() }, { selectedWeek = it.toInt() }, Modifier.fillMaxWidth().padding(bottom = 8.dp))
                }
            }

            Picker("Proje Seçin", if (selectedProject.isEmpty()) "Seçiniz" else selectedProject, projectOptions, { 
                if (it != "Seçiniz") selectedProject = it else selectedProject = ""
            }, Modifier.fillMaxWidth().padding(bottom = 8.dp))

            Spacer(Modifier.height(8.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text("Seçilen Hafta Özeti", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(4.dp))
                    Text("Çalışma: $totalHours Saat (€$customerRate / Saat)", fontSize = 13.sp)
                    Text("Fiş / Gider: $totalExpenses €", fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("BTW (KDV): ", fontWeight = FontWeight.Medium, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Box {
                    OutlinedButton(onClick = { btwMenuExpanded = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 48.dp), border = BorderStroke(1.dp, ComposeColor.LightGray)) {
                        Text("%${btwRate.toInt()}")
                    }
                    DropdownMenu(expanded = btwMenuExpanded, onDismissRequest = { btwMenuExpanded = false }) {
                        listOf(0.0, 9.0, 21.0).forEach { rate ->
                            DropdownMenuItem(text = { Text("%${rate.toInt()}") }, onClick = { btwRate = rate; btwMenuExpanded = false })
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, ComposeColor.LightGray), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Uren ($totalHours x €$customerRate)"); Text("€$totalLabor") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Kosten"); Text("€$totalExpenses") }
                    Divider(Modifier.padding(vertical = 4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Subtotaal"); Text("€$subtotal") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("BTW (%${btwRate.toInt()})"); Text("€$btwAmount") }
                    Divider(Modifier.padding(vertical = 4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Totaal", fontWeight = FontWeight.Bold); Text("€$grandTotal", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                }
            }

            Spacer(Modifier.height(16.dp))

            Button(
                onClick = {
                    if (selectedProject.isNotEmpty()) {
                        val projectsInWeek = weekData.map { it.project }.distinct()
                        val currentIndex = projectsInWeek.indexOf(selectedProject) + 1
                        val sequenceNumber = String.format("%02d", currentIndex)
                        
                        val nextCounter = state.sentInvoices.size + 1
                        val counterStr = String.format("%03d", nextCounter)
                        
                        val invNumber = "${selectedYear}W${selectedWeek}-${sequenceNumber}-${counterStr}"
                        
                        BillitManager.sendInvoice(ctx, state, selectedProject, invNumber, grandTotal, btwRate, subtotal) { newState ->
                            onChange(newState)
                        }
                    } else {
                        Toast.makeText(ctx, "Lütfen önce bir proje seçin.", Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) { Text("Faturayı Billit'e Gönder", fontSize = 15.sp) }
        }

        // 2. BÖLÜM: GÖNDERİLEN FATURALAR LİSTESİ
        if (state.sentInvoices.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("🧾 Gönderilen Faturalar", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 8.dp))
            
            state.sentInvoices.reversed().forEach { inv ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, ComposeColor.LightGray),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(inv.invoiceNumber, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                            Text(inv.customerName, fontSize = 12.sp)
                            Text("${inv.date} | ${inv.projectName}", fontSize = 11.sp, color = ComposeColor.Gray)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("€${"%.2f".format(inv.amount)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            TextButton(
                                onClick = { 
                                    editingInvoice = inv
                                    editInvNumber = inv.invoiceNumber
                                    editCustomerName = inv.customerName
                                    editProjectName = inv.projectName
                                    editAmount = inv.amount.toString()
                                },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("✏️ Düzenle", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    // DÜZENLEME PENCERESİ (DIALOG)
    if (editingInvoice != null) {
        AlertDialog(
            onDismissRequest = { editingInvoice = null },
            title = { Text("Faturayı Düzenle") },
            text = {
                Column {
                    OutlinedTextField(value = editInvNumber, onValueChange = { editInvNumber = it }, label = { Text("Fatura No") }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    OutlinedTextField(value = editCustomerName, onValueChange = { editCustomerName = it }, label = { Text("Müşteri Adı") }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    OutlinedTextField(value = editProjectName, onValueChange = { editProjectName = it }, label = { Text("Proje Adı") }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    OutlinedTextField(value = editAmount, onValueChange = { editAmount = it }, label = { Text("Tutar (€)") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val updatedList = state.sentInvoices.map { 
                        if (it.invoiceNumber == editingInvoice?.invoiceNumber) {
                            it.copy(
                                invoiceNumber = editInvNumber,
                                customerName = editCustomerName,
                                projectName = editProjectName,
                                amount = editAmount.toDoubleOrNull() ?: it.amount
                            )
                        } else it
                    }
                    onChange(state.copy(sentInvoices = updatedList))
                    editingInvoice = null
                }) { Text("Kaydet") }
            },
            dismissButton = {
                TextButton(onClick = { editingInvoice = null }) { Text("İptal") }
            }
        )
    }
}
