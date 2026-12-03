package com.admtechnics.werkbon

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    var reverseCharge by rememberSaveable { mutableStateOf(true) }
    var btwMenuExpanded by remember { mutableStateOf(false) }

    var reference by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var manual by rememberSaveable { mutableStateOf(false) }
    var manualAmount by rememberSaveable { mutableStateOf("") }
    var approval by remember { mutableStateOf<Bestelling?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            reading = true
            scope.launch {
                try {
                    val order = withContext(Dispatchers.IO) { BestellingReader.read(ctx, uri) }
                    val project = state.projects.filter { it.code.equals(order.project, true) }.singleOrNull() ?: error("Proje bulunamadı veya birden fazla kayıt var")
                    selectedWeek = order.week
                    selectedProject = "${project.code} - ${project.name}"
                    approval = order
                    reference = order.reference
                    description = ""
                    manual = false
                    message = "PDF okundu. Çalışma yılını ve tutarı kontrol edin."
                } catch (e: Exception) {
                    message = "PDF okunamadı: ${e.message}"
                } finally { reading = false }
            }
        }
    }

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

    LaunchedEffect(selectedProject, selectedYear, state.customers, state.projects) {
        if (selectedProject.isNotEmpty()) {
            val proj = state.projects.find { "${it.code} - ${it.name}" == selectedProject }
            val customer = state.customers.find { it.name == proj?.customerName }
            customerRate = if (customer?.name?.contains("FRIED VAN DE LAAR", ignoreCase = true) == true && selectedYear == 2026) 46.61 else if (customer?.name?.contains("FRIED VAN DE LAAR", ignoreCase = true) == true && selectedYear == 2027) 48.0 else customer?.rate ?: 46.61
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
    val calculatedSubtotal = r2(totalLabor + totalExpenses)
    val enteredAmount = manualAmount.replace(',', '.').toDoubleOrNull()
    val subtotal = if (manual) r2(enteredAmount ?: 0.0) else calculatedSubtotal
    val order = approval
    val selectedCode = state.projects.find { "${it.code} - ${it.name}" == selectedProject }?.code
    val matchesOrder = order == null || (selectedCode.equals(order.project, true) && selectedWeek == order.week && kotlin.math.abs(subtotal - order.amount) < 0.005 && reference.trim().equals(order.reference, true))
    val matchingProformas = state.proformas.filter { it.projectName == selectedProject && it.year == selectedYear && it.week == selectedWeek && kotlin.math.abs(it.subtotal - (order?.amount ?: subtotal)) < 0.005 && it.invoiceNumber.isBlank() && (it.reference.isBlank() || it.reference.equals(reference.trim(), true)) }
    val matchedProforma = matchingProformas.singleOrNull()
    val orderKey = reference.substringBefore('/').trim()
    val duplicateOrder = state.sentInvoices.any { inv -> orderKey.isNotBlank() && inv.reference.substringBefore('/').trim().equals(orderKey, true) }
    val duplicateWork = BillitManager.duplicateWork(state, selectedProject, selectedYear, selectedWeek)
    val duplicate = duplicateOrder || duplicateWork != null
    val canSend = !busy && !reading && selectedProject.isNotBlank() && subtotal.isFinite() && subtotal > 0 && matchesOrder && !duplicate
    val finalDescription = description.ifBlank { "Uitgevoerde werken in W$selectedWeek te ${selectedProject.substringAfter(" - ")}" }
    val btwAmount = r2(subtotal * (btwRate / 100.0))
    val grandTotal = r2(subtotal + btwAmount)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        TopHeaderCard(title)

        // 1. BÖLÜM: FATURA OLUŞTURMA
        PremiumCard {
            Title("Fatura Oluştur")
            OutlinedButton(onClick = { picker.launch(arrayOf("application/pdf")) }, enabled = !busy && !reading, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Bestelling PDF Yükle") }
            if (message.isNotBlank()) Text(message)
            if (order != null) {
                Text("${order.reference} · W${order.week} · €${money14(order.amount)}")
                Text(if (matchesOrder) "Sipariş tutarı eşleşiyor" else "Sipariş ve seçilen kayıt uyuşmuyor", color = if (matchesOrder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                if (matchedProforma != null && matchesOrder) {
                    Text("Proforma eşleşti")
                    if (matchedProforma.reference.isBlank()) TextButton(onClick = { onChange(state.copy(proformas = state.proformas.map { if (it.id == matchedProforma.id) it.copy(reference = order.reference) else it })) }, enabled = !busy && !duplicate) { Text("Proforma onayını kaydet") }
                } else Text("Tekil proforma eşleşmesi yok; mevcut fatura akışı kullanılabilir.")
                TextButton(onClick = { manual = true; manualAmount = order.amount.toString() }, enabled = !busy) { Text("Bestelling tutarını kullan") }
                TextButton(onClick = { approval = null; reference = ""; message = "" }, enabled = !busy) { Text("PDF seçimini kaldır") }
            }
            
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
                    Text("Çalışma: $totalHours Saat (€${money14(customerRate)} / Saat)", fontSize = 13.sp)
                    Text("Fiş / Gider: ${money14(totalExpenses)} €", fontSize = 13.sp)
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("BTW (KDV): ", fontWeight = FontWeight.Medium, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Box {
                    OutlinedButton(onClick = { btwMenuExpanded = true }, shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 48.dp), border = BorderStroke(1.dp, ComposeColor.LightGray)) {
                        Text(if (reverseCharge && btwRate == 0.0) "BTW verlegd" else "%${btwRate.toInt()}")
                    }
                    DropdownMenu(expanded = btwMenuExpanded, onDismissRequest = { btwMenuExpanded = false }) {
                        DropdownMenuItem(text = { Text("BTW verlegd / Medecontractant") }, onClick = { btwRate = 0.0; reverseCharge = true; btwMenuExpanded = false })
                        listOf(0.0, 6.0, 9.0, 12.0, 21.0).forEach { rate ->
                            DropdownMenuItem(text = { Text("%${rate.toInt()}") }, onClick = { btwRate = rate; reverseCharge = false; btwMenuExpanded = false })
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, ComposeColor.LightGray), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    if (manual) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Manuel tutar"); Text("€${money14(subtotal)}") }
                    } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Uren ($totalHours x €${money14(customerRate)})"); Text("€${money14(totalLabor)}") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Kosten"); Text("€${money14(totalExpenses)}") }
                    }
                    Divider(Modifier.padding(vertical = 4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Subtotaal"); Text("€${money14(subtotal)}") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("BTW (%${btwRate.toInt()})"); Text("€${money14(btwAmount)}") }
                    Divider(Modifier.padding(vertical = 4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Totaal", fontWeight = FontWeight.Bold); Text("€${money14(grandTotal)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                }
            }

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(value = reference, onValueChange = { reference = it }, label = { Text("Uw referentie") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
            OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Omschrijving (isteğe bağlı)") }, placeholder = { Text(finalDescription) }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = manual, onCheckedChange = { manual = it; if (it) manualAmount = calculatedSubtotal.toString() }, enabled = !busy)
                Text("Manuel tutar (BTW hariç)")
            }
            if (manual) OutlinedTextField(value = manualAmount, onValueChange = { manualAmount = it }, label = { Text("Tutar (€)") }, modifier = Modifier.fillMaxWidth(), enabled = !busy)
            if (duplicateOrder) Text("Bu sipariş numarası daha önce gönderilmiş.", color = MaterialTheme.colorScheme.error)
            if (duplicateWork != null) Text("Bu çalışma daha önce faturalanmış: ${duplicateWork.invoiceNumber}. Tekrar gönderilemez.", color = MaterialTheme.colorScheme.error)
            Button(onClick = { confirm = true }, enabled = canSend, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Gönderiliyor..." else "Faturayı Billit'e Gönder") }

        }

        // 2. BÖLÜM: GÖNDERİLEN FATURALAR LİSTESİ
        if (state.sentInvoices.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Gönderilen Faturalar", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 8.dp))
            
            var historyQuery by remember { mutableStateOf("") }
            Field("Fatura, proje veya müşteri ara", historyQuery) { historyQuery = it }
            state.sentInvoices.reversed().filter { "${it.invoiceNumber} ${it.projectName} ${it.customerName} ${it.reference}".contains(historyQuery, ignoreCase = true) }.forEach { inv ->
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
                            if (inv.reference.isNotBlank()) Text(inv.reference, fontSize = 12.sp)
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
                                Text("Düzenle", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Sandbox fatura onayı") },
        text = { Text("$selectedYear / W$selectedWeek\n$selectedProject\n$finalDescription\n$reference\nBTW: ${if (reverseCharge && btwRate == 0.0) "Verlegging van heffing" else "%${btwRate.toInt()}"}\nToplam: €${money14(grandTotal)}") },
        confirmButton = { TextButton(enabled = canSend, onClick = {
            confirm = false
            busy = true
            val sequenceNumber = String.format("%02d", weekData.map { it.project }.distinct().indexOf(selectedProject) + 1)
            val counterStr = String.format("%03d", state.sentInvoices.size + 1)
            val invNumber = "${selectedYear}W${selectedWeek}-${sequenceNumber}-${counterStr}"
            BillitManager.sendInvoice(ctx, state, selectedProject, invNumber, grandTotal, btwRate, subtotal, reference.trim(), finalDescription, reverseCharge, { busy = false }) { newState ->
                onChange(if (matchedProforma != null && order != null && matchesOrder) newState.copy(proformas = newState.proformas.map { if (it.id == matchedProforma.id) it.copy(reference = order.reference, invoiceNumber = invNumber) else it }) else newState)
            }
        }) { Text("Gönder") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("İptal") } }
    )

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

private fun money14(value: Double): String = String.format(java.util.Locale.forLanguageTag("nl-BE"), "%.2f", value)
