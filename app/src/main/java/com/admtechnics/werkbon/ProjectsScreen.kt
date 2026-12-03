package com.admtechnics.werkbon

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.time.format.DateTimeFormatter

@Composable
fun ProjectsScreen(state: AppState, onChange: (AppState) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newCode by remember { mutableStateOf("") }
    var selectedCustomer by remember { mutableStateOf("") }
    
    var editProjectIndex by remember { mutableStateOf(-1) }

    val customerNames = state.customers.map { it.name }
    val weeksData = WeekStore.load(ctx)
    val expensesData = ExpenseStore.load(ctx)
    val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        TopHeaderCard("Projeler")

        PremiumCard {
            Title(if (editProjectIndex >= 0) "Projeyi Düzenle" else "Yeni Proje Ekle")
            Field("Proje / Müşteri adı", newName) { newName = it }
            Spacer(Modifier.height(4.dp))
            Field("Proje kodu (örn. E260320)", newCode) { newCode = it }
            Spacer(Modifier.height(4.dp))
            
            if (customerNames.isNotEmpty()) {
                Picker("Firma / Müşteri Seçin", if (selectedCustomer.isEmpty()) "Seçiniz" else selectedCustomer, listOf("Seçiniz") + customerNames, { 
                    if (it != "Seçiniz") selectedCustomer = it else selectedCustomer = ""
                }, Modifier.fillMaxWidth().padding(bottom = 4.dp))
            }
            
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                if (newName.isNotBlank()) {
                    val code = newCode.trim().ifEmpty { "E260000" }
                    if (editProjectIndex >= 0) {
                        val updated = state.projects.toMutableList()
                        updated[editProjectIndex] = Project(code, newName.trim(), selectedCustomer)
                        onChange(state.copy(projects = updated))
                        editProjectIndex = -1
                    } else {
                        onChange(state.copy(projects = state.projects + Project(code, newName.trim(), selectedCustomer)))
                    }
                    newName = ""; newCode = ""; selectedCustomer = ""
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) { 
                Text(if (editProjectIndex >= 0) "Projeyi Güncelle" else "Projeyi Kaydet", fontSize = 13.sp) 
            }
        }

        Title("Mevcut Projeler ve Geçmiş")
        
        Field("Proje veya müşteri ara", query) { query = it }
        state.projects.forEachIndexed { i, p ->
            if (query.isNotBlank() && !"${p.name} ${p.code} ${p.customerName}".contains(query, ignoreCase = true)) return@forEachIndexed
            key(i, p.code) {
            var isExpanded by remember { mutableStateOf(false) }
            val rotationState by animateFloatAsState(if (isExpanded) 180f else 0f)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, Color(0xFFE2E8F0)), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column {
                    Row(Modifier.fillMaxWidth().clickable { isExpanded = !isExpanded }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
                            val customerText = if (p.customerName.isBlank()) "Müşteri Yok" else p.customerName
                            Text("${p.code} - $customerText", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Default.KeyboardArrowDown, "Detaylar", modifier = Modifier.rotate(rotationState))
                    }

                    AnimatedVisibility(visible = isExpanded) {
                        Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                            Divider(color = Color(0xFFE2E8F0))
                            Spacer(Modifier.height(8.dp))
                            
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { 
                                    newName = p.name; newCode = p.code; selectedCustomer = p.customerName
                                    editProjectIndex = i 
                                }, modifier = Modifier.heightIn(min = 48.dp)) { 
                                    Text("Düzenle", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp) 
                                }
                                TextButton(onClick = { onChange(state.copy(projects = state.projects.toMutableList().also { l -> l.removeAt(i) })) }, modifier = Modifier.heightIn(min = 48.dp)) { 
                                    Text("🗑️ Sil", color = MaterialTheme.colorScheme.error, fontSize = 11.sp) 
                                }
                            }

                            val projectFullName = "${p.code} - ${p.name}"
                            val projEntriesWithWeek = mutableListOf<Pair<String, WorkEntry>>()
                            
                            weeksData.forEach { (weekKey, entries) ->
                                entries.filter { it.project == projectFullName }.forEach { entry ->
                                    projEntriesWithWeek.add(weekKey to entry)
                                }
                            }
                            
                            Text("Projeye Ait Geçmiş Çalışma Kayıtları", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                            
                            if (projEntriesWithWeek.isEmpty()) {
                                Text("Kayıt yok.", fontSize = 12.sp)
                            } else {
                                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(12.dp))) {
                                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)).padding(vertical = 6.dp)) {
                                        TableHeader("Tarih", 1f); TableHeader("Gün", 1f); TableHeader("Çalışan", 1f); TableHeader("Saat", 1f)
                                    }
                                    projEntriesWithWeek.sortedBy { it.first }.forEachIndexed { index, (weekKey, e) ->
                                        val bgColor = if (index % 2 == 0) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                                        
                                        val year = weekKey.substringBefore("-W").toInt()
                                        val week = weekKey.substringAfter("-W").toInt()
                                        val mon = mondayOf(year, week)
                                        val entryDate = mon.plusDays(e.day.toLong()).format(dateFmt)
                                        
                                        Row(Modifier.fillMaxWidth().background(bgColor).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            TableCell(entryDate, 1f)
                                            TableCell(dayTr[e.day], 1f)
                                            TableCell(e.worker, 1f)
                                            TableCell("${hm(e.start)}-${hm(e.end)}", 1f)
                                        }
                                        Divider(color = Color.LightGray.copy(alpha = 0.5f))
                                    }
                                }
                            }

                            Spacer(Modifier.height(8.dp))

                            val projExpenses = expensesData.values.flatten().filter { it.project == projectFullName }
                            Text("Projeye Ait Fiş ve Gider Detayları", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                            
                            if (projExpenses.isEmpty()) {
                                Text("Kayıt yok.", fontSize = 12.sp)
                            } else {
                                projExpenses.forEachIndexed { idx, ex ->
                                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, Color(0xFFE2E8F0)), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (ex.image.isNotEmpty()) {
                                                val file = File(receiptsDir(ctx), ex.image)
                                                if (file.exists()) {
                                                    val bmp = decodeSampled(file, 8)
                                                    if (bmp != null) { Image(bitmap = bmp, contentDescription = "Fiş", modifier = Modifier.size(40.dp).padding(end = 8.dp), contentScale = ContentScale.Crop) }
                                                }
                                            }
                                            Column(Modifier.weight(1f)) {
                                                Text("Doc ${idx + 1} - ${ex.category}", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                                                Text(dayTr[ex.day], fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text("€${ex.amount}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        Spacer(Modifier.height(12.dp))
    }
}
