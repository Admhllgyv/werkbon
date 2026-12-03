package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.time.format.DateTimeFormatter

@Composable
fun ProjectsScreen(state: AppState, onChange: (AppState) -> Unit) {
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var newName by rememberSaveable { mutableStateOf("") }
    var newCode by rememberSaveable { mutableStateOf("") }
    var selectedCustomer by rememberSaveable { mutableStateOf("") }
    var selectedIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf("") }
    val customerNames = state.customers.map { it.name }.distinct()
    val weeks = remember { WeekStore.load(ctx) }
    val expenses = remember { ExpenseStore.load(ctx) }

    AdmScreen {
        AdmCard {
            AdmSection("Yeni proje ekle", Icons.Default.Add)
            AdmField("", newName, { newName = it; error = "" }, icon = Icons.Default.WorkOutline, placeholder = "Proje / müşteri adı")
            AdmField("", newCode, { newCode = it; error = "" }, icon = Icons.Default.Tag, placeholder = "Proje kodu (örn. E260320)")
            Picker("Firma / müşteri", selectedCustomer.ifBlank { "Müşteri seçin" }, customerNames,
                { selectedCustomer = it }, Modifier.fillMaxWidth())
            if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            AdmAction("Projeyi kaydet", {
                val name = newName.trim(); val code = newCode.trim()
                if (state.projects.any { it.code.equals(code, true) && it.name.equals(name, true) }) error = "Bu proje zaten kayıtlı."
                else {
                    onChange(state.copy(projects = state.projects + Project(code, name, selectedCustomer)))
                    newName = ""; newCode = ""; selectedCustomer = ""; error = ""
                }
            }, icon = Icons.Default.Check, enabled = newName.isNotBlank() && newCode.isNotBlank())
        }
        AdmSection("Mevcut projeler", Icons.Default.FolderOpen)
        AdmField("", query, { query = it }, icon = Icons.Default.Search, placeholder = "Proje veya müşteri ara…")
        val filtered = state.projects.withIndex().filter { "${it.value.code} ${it.value.name} ${it.value.customerName}".contains(query, ignoreCase = true) }
        if (filtered.isEmpty()) AdmEmpty(if (query.isBlank()) "İlk projenizi ekleyin" else "Sonuç bulunamadı", if (query.isBlank()) "Çalışma ve giderler projeler altında tutulur." else "Başka bir proje adı veya koduyla arayın.", Icons.Default.FolderOpen)
        else AdmCard(padding = 0.dp) {
            filtered.forEachIndexed { index, item ->
                val project = item.value
                AdmListRow("${project.code} · ${project.name}", project.customerName.ifBlank { "Firma seçilmedi" }, Icons.Default.FolderOpen,
                    trailing = { Icon(Icons.Default.ChevronRight, "Proje ayrıntıları") }, onClick = { selectedIndex = item.index })
                if (index < filtered.lastIndex) AdmDivider()
            }
        }
    }

    selectedIndex?.let { index ->
        state.projects.getOrNull(index)?.let { project ->
            ProjectDetails(project, state, weeks, expenses, { selectedIndex = null }, { updated ->
                onChange(state.copy(projects = state.projects.toMutableList().also { it[index] = updated })); selectedIndex = null
            }, {
                onChange(state.copy(projects = state.projects.toMutableList().also { it.removeAt(index) })); selectedIndex = null
            })
        }
    }
}

@Composable
private fun ProjectDetails(
    project: Project, state: AppState, weeks: Map<String, List<WorkEntry>>, expenses: Map<String, List<Expense>>,
    onDismiss: () -> Unit, onSave: (Project) -> Unit, onDelete: () -> Unit
) {
    val ctx = LocalContext.current
    var edit by rememberSaveable(project) { mutableStateOf(false) }
    var name by rememberSaveable(project) { mutableStateOf(project.name) }
    var code by rememberSaveable(project) { mutableStateOf(project.code) }
    var customer by rememberSaveable(project) { mutableStateOf(project.customerName) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val fullName = "${project.code} - ${project.name}"
    val uniqueCode = state.projects.count { it.code.trim().equals(project.code.trim(), true) } == 1
    fun belongs(label: String) = label == fullName || (uniqueCode && label.substringBefore(" - ").trim().equals(project.code.trim(), true))
    val work = weeks.flatMap { (weekKey, rows) -> rows.filter { belongs(it.project) }.map { weekKey to it } }
    val costs = expenses.values.flatten().filter { belongs(it.project) }
    val codeUsed = work.isNotEmpty() || costs.isNotEmpty() || state.proformas.any { belongs(it.projectName) } || state.sentInvoices.any { belongs(it.projectName) || it.workProjectCode.equals(project.code, true) }
    val formatter = DateTimeFormatter.ofPattern("dd MMM yyyy", java.util.Locale("tr", "TR"))

    AdmSheet(if (edit) "Projeyi düzenle" else project.name, onDismiss, project.code) {
        if (edit) {
            AdmField("Proje adı", name, { name = it; error = "" }, icon = Icons.Default.WorkOutline)
            if (codeUsed) AdmListRow(project.code, "Kayıtlarda kullanılan proje kodu", Icons.Default.Tag)
            else AdmField("Proje kodu", code, { code = it; error = "" }, icon = Icons.Default.Tag)
            Picker("Firma / müşteri", customer.ifBlank { "Müşteri seçin" }, state.customers.map { it.name }.distinct(), { customer = it }, Modifier.fillMaxWidth())
            if (codeUsed) Text("Geçmiş kayıtların eşleşmesi için proje kodu korunur. Proje adını ve bağlı firmayı düzenleyebilirsiniz.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            AdmAction("Değişiklikleri kaydet", {
                val updated = Project(code.trim(), name.trim(), customer)
                if (state.projects.any { it !== project && it.code.equals(updated.code, true) && it.name.equals(updated.name, true) }) error = "Aynı kod ve adda başka bir proje var."
                else onSave(updated)
            }, icon = Icons.Default.Check, enabled = name.isNotBlank() && code.isNotBlank())
            AdmAction("Ayrıntılara dön", { edit = false }, icon = Icons.Default.ArrowBack, primary = false)
        } else {
            AdmListRow(project.customerName.ifBlank { "Firma seçilmedi" }, "Bağlı müşteri", Icons.Default.Business)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdmStat("Toplam çalışma", "${hoursText(work.sumOf { it.second.hours() })} sa", Icons.Default.Schedule, Modifier.weight(1f))
                AdmStat("Fiş ve gider", money(costs.sumOf { it.amount }), Icons.Default.ReceiptLong, Modifier.weight(1f))
            }
            AdmAction("Projeyi düzenle", { edit = true }, icon = Icons.Default.Edit)
            AdmSection("Çalışma geçmişi", Icons.Default.History)
            if (work.isEmpty()) Text("Henüz çalışma kaydı yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            work.mapNotNull { (key, entry) ->
                runCatching { mondayOf(key.substringBefore("-W").toInt(), key.substringAfter("-W").toInt()).plusDays(entry.day.toLong()) to entry }.getOrNull()
            }.sortedByDescending { it.first }.forEach { (date, entry) ->
                AdmListRow(entry.worker, "${date.format(formatter)} · ${hm(entry.start)} – ${hm(entry.end)}", Icons.Default.PersonOutline,
                    trailing = { Text("${hoursText(entry.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
                AdmDivider()
            }
            AdmSection("Fiş ve gider geçmişi", Icons.Default.ReceiptLong)
            if (costs.isEmpty()) Text("Henüz gider kaydı yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            costs.forEach { expense ->
                AdmListRow(expense.category, dayTr.getOrElse(expense.day) { "" }, Icons.Default.ReceiptLong,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (expense.image.isNotBlank()) Thumb(File(receiptsDir(ctx), expense.image))
                            Text(money(expense.amount), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                    })
                AdmDivider()
            }
            TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.DeleteOutline, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(6.dp)); Text("Projeyi sil", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirmDelete) AdmConfirm("Proje silinsin mi?", "${project.code} · ${project.name} proje listesinden kaldırılacak. Geçmiş çalışma, gider ve fatura kayıtları tutulur; bu projeyle yeni fatura oluşturmak için projeyi yeniden eklemeniz gerekir.", "Projeyi sil", { confirmDelete = false; onDelete() }, { confirmDelete = false }, destructive = true)
}
