package com.admtechnics.werkbon

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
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
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProformaScreen(state: AppState, onChange: (AppState) -> Unit, title: String) {
    var activePdf by remember { mutableStateOf<java.io.File?>(null) }
    activePdf?.let { PdfActionDialog(it) { activePdf = null } }
    val ctx = LocalContext.current
    
    var selectedProject by rememberSaveable { mutableStateOf("") }
    var selectedYear by rememberSaveable { mutableStateOf(WeekNav.year) }
    var selectedWeek by rememberSaveable { mutableStateOf(WeekNav.week) }
    
    var customerRate by remember { mutableStateOf(46.61) }
    var btwRate by rememberSaveable { mutableStateOf(0.0) } 
    var btwMenuExpanded by remember { mutableStateOf(false) }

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
            customerRate = if (customer?.name?.contains("FRIED VAN DE LAAR", true) == true && selectedYear == 2026) 46.61 else if (customer?.name?.contains("FRIED VAN DE LAAR", true) == true && selectedYear == 2027) 48.0 else customer?.rate ?: 46.61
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        TopHeaderCard(title)

        PremiumCard {
            Title("Proforma Oluştur")
            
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

            Spacer(Modifier.height(8.dp))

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

            Spacer(Modifier.height(8.dp))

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

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = {
                    if (selectedProject.isNotEmpty()) {
                        val pdfFile = createProformaPdfFile(ctx, state, selectedProject, selectedYear, selectedWeek, totalHours, customerRate, totalLabor, totalExpenses, subtotal, btwRate, btwAmount, grandTotal)
                        val existing = state.proformas.any { it.projectName == selectedProject && it.year == selectedYear && it.week == selectedWeek && kotlin.math.abs(it.subtotal - subtotal) < 0.005 }
                        if (!existing) {
                            val record = Proforma(java.util.UUID.randomUUID().toString(), selectedProject, SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date()), listOf(ProformaItem("Uren", totalHours, customerRate), ProformaItem("Kosten", 1.0, totalExpenses)), year = selectedYear, week = selectedWeek, subtotal = subtotal)
                            onChange(state.copy(proformas = state.proformas + record))
                        }
                        activePdf = pdfFile
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp)
            ) { Text("Proforma PDF Oluştur", fontSize = 15.sp) }
        }
        PremiumCard {
            Title("Proforma Geçmişi")
            if (state.proformas.isEmpty()) Text("Henüz kayıt yok.")
            state.proformas.asReversed().forEach { record ->
                Text(record.projectName, fontWeight = FontWeight.Bold)
                Text("${record.year} / W${record.week} · €${String.format(Locale.GERMANY, "%.2f", record.subtotal)}")
                Text(when { record.invoiceNumber.isNotBlank() -> "Faturalandı: ${record.invoiceNumber}"; record.reference.isNotBlank() -> "Onaylandı: ${record.reference}"; else -> "Onay bekliyor" }, color = when { record.invoiceNumber.isNotBlank() -> ComposeColor(0xFF047857); record.reference.isNotBlank() -> ComposeColor(0xFF1F4E78); else -> ComposeColor(0xFF9A5B12) })
                Divider(Modifier.padding(vertical = 8.dp))
            }
        }
    }
}

// PDF ÇIKTISI (Aynı)
fun createProformaPdfFile(
    ctx: Context, state: AppState, projectFullName: String, year: Int, week: Int,
    totalHours: Double, rate: Double, totalLabor: Double, totalExpenses: Double,
    subtotal: Double, btwRate: Double, btwAmount: Double, grandTotal: Double
): File {
    val doc = PdfDocument()
    val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
    val page = doc.startPage(pageInfo)
    val canvas = page.canvas
    val fontRegular = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    val fontBold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    val paintText = Paint().apply { isAntiAlias = true; color = android.graphics.Color.BLACK; textSize = 9f; typeface = fontRegular }
    val paintBold = Paint().apply { isAntiAlias = true; color = android.graphics.Color.BLACK; textSize = 9f; typeface = fontBold }
    val paintLine = Paint().apply { isAntiAlias = true; color = android.graphics.Color.BLACK; strokeWidth = 0.8f }
    var y = 70f
    val leftMargin = 50f
    val rightMargin = 545f
    val rightColX = 320f
    val priceColX = 470f 
    val rightAlignX = 540f
    val proj = state.projects.find { "${it.code} - ${it.name}" == projectFullName }
    val customer = state.customers.find { it.name == proj?.customerName }

    var leftY = y
    if (customer != null) {
        canvas.drawText(customer.name, leftMargin, leftY, paintBold); leftY += 14f
        canvas.drawText(listOf(listOf(customer.street, customer.houseNumber).filter { it.isNotBlank() }.joinToString(" "), listOf(customer.zipCode, customer.city).filter { it.isNotBlank() }.joinToString(" "), customer.country).filter { it.isNotBlank() }.joinToString(", "), leftMargin, leftY, paintText); leftY += 14f
        if (customer.btw.isNotBlank()) canvas.drawText("BTW: ${customer.btw}", leftMargin, leftY, paintText)
    } else {
        canvas.drawText("Müşteri Bilgisi Yok", leftMargin, leftY, paintBold)
    }

    var rightY = y
    canvas.drawText(state.compName, rightColX, rightY, paintBold); rightY += 14f
    canvas.drawText(listOf(listOf(state.compStreet, state.compHouseNumber).filter { it.isNotBlank() }.joinToString(" "), listOf(state.compZipCode, state.compCity).filter { it.isNotBlank() }.joinToString(" "), state.compCountry).filter { it.isNotBlank() }.joinToString(", "), rightColX, rightY, paintText); rightY += 14f
    canvas.drawText("BTW: ${state.compBtw}", rightColX, rightY, paintText); rightY += 14f
    if (state.compGsm.isNotBlank()) canvas.drawText("GSM: ${state.compGsm}", rightColX, rightY, paintText)

    y = 190f
    val dateStr = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date())
    canvas.drawText(dateStr, leftMargin, y, paintText)
    y += 30f
    canvas.drawText("$projectFullName", leftMargin, y, paintBold)
    y += 15f
    canvas.drawText("Week $week", leftMargin, y, paintText)
    y += 50f
    canvas.drawText("Gepresteerde uren", leftMargin, y, paintBold)
    y += 15f
    val hoursText = "${fmt(totalHours)} uur à €${"%.2f".format(rate).replace('.', ',')}"
    canvas.drawText(hoursText, leftMargin, y, paintText)
    canvas.drawText("€", priceColX, y, paintText)
    val laborStr = "%.2f".format(totalLabor).replace('.', ',')
    canvas.drawText(laborStr, rightAlignX - paintText.measureText(laborStr), y, paintText)
    y += 25f
    canvas.drawText("Kosten", leftMargin, y, paintBold)
    canvas.drawText("€", priceColX, y, paintText)
    val expStr = "%.2f".format(totalExpenses).replace('.', ',')
    canvas.drawText(expStr, rightAlignX - paintText.measureText(expStr), y, paintText)
    y += 40f
    canvas.drawLine(priceColX, y, rightMargin, y, paintLine)
    y += 20f
    canvas.drawText("Subtotaal", leftMargin, y, paintBold)
    canvas.drawText("€", priceColX, y, paintText)
    val subStr = "%.2f".format(subtotal).replace('.', ',')
    canvas.drawText(subStr, rightAlignX - paintText.measureText(subStr), y, paintText)
    y += 20f
    if (btwRate == 0.0) {
        canvas.drawText("BTW verlegd 0 %", leftMargin, y, paintBold)
        canvas.drawText("€", priceColX, y, paintText)
        canvas.drawText("-", rightAlignX - paintText.measureText("-"), y, paintText)
    } else {
        canvas.drawText("BTW ${btwRate.toInt()} %", leftMargin, y, paintBold)
        canvas.drawText("€", priceColX, y, paintText)
        val btwStr = "%.2f".format(btwAmount).replace('.', ',')
        canvas.drawText(btwStr, rightAlignX - paintText.measureText(btwStr), y, paintText)
    }
    y += 25f
    canvas.drawLine(priceColX, y, rightMargin, y, paintLine)
    y += 25f
    canvas.drawText("Totaal", leftMargin, y, paintBold)
    canvas.drawText("€", priceColX, y, paintBold)
    val totalStr = "%.2f".format(grandTotal).replace('.', ',')
    canvas.drawText(totalStr, rightAlignX - paintBold.measureText(totalStr), y, paintBold)
    y += 80f
    val notes = listOf(
        "Manurenlijst toevoegen als PDF toevoegen in mail",
        "Eventuele bonnen van parkeerkosten toevoegen in mail",
        "Factuur Hotelovernachtingen toevoegen in mail",
        "Eventuele werkbon indien deze is verstrekt door FVDL (betreft geen urenstaat of weekstaat)",
        "Materialen middels een apart PDF af leveren."
    )
    notes.forEach { note ->
        canvas.drawText(note, leftMargin, y, paintText)
        y += 15f
    }
    doc.finishPage(page)
    val file = File(ctx.filesDir, "Proforma_${proj?.name?.replace(" ", "_")}_W$week.pdf")
    try {
        val out = FileOutputStream(file); doc.writeTo(out); out.close(); doc.close()
    } catch (e: Exception) { Toast.makeText(ctx, "PDF hatası: ${e.message}", Toast.LENGTH_LONG).show() }
    return file
}

fun showProformaPdfOptions(ctx: Context, file: File) {
    val options = arrayOf("👁️ Görüntüle", "İndir (Kaydet)", "Paylaş")
    android.app.AlertDialog.Builder(ctx).setTitle("Proforma PDF İşlemleri").setItems(options) { _, which ->
        when (which) {
            0 -> {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, "application/pdf"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY) }
                ctx.startActivity(intent)
            }
            1 -> {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                ctx.startActivity(Intent.createChooser(intent, "Proforma PDF Kaydet/Gönder"))
            }
            2 -> {
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply { type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                ctx.startActivity(Intent.createChooser(intent, "Proforma PDF Paylaş"))
            }
        }
    }.show()
}
