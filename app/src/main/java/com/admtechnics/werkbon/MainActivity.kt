package com.admtechnics.werkbon

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.admtechnics.werkbon.ui.theme.*
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val ctx = applicationContext
            var state by remember { mutableStateOf(Store.load(ctx)) }
            val primaryColor = getPrimaryColor(state.themeName)

            WerkbonTheme(primaryColor = primaryColor) {
                WerkbonApp(state) { newState ->
                    state = newState
                    Store.save(ctx, newState)
                }
            }
        }
    }
}

@Composable
fun WerkbonApp(state: AppState, onChange: (AppState) -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(7) }
    var more by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current

    LaunchedEffect(Unit) { BackupManager.autoBackupIfNeeded(ctx) }

    data class TabItem(val title: String, val icon: ImageVector)
    val tabs = listOf(
        TabItem("Werkbon", Icons.Default.Assignment),
        TabItem("Özet", Icons.Default.BarChart),
        TabItem("Aylık", Icons.Default.CalendarMonth),
        TabItem("Projeler", Icons.Default.Folder),
        TabItem("Proforma", Icons.Default.Description),
        TabItem("Faturalar", Icons.Default.Receipt),
        TabItem("Ayarlar", Icons.Default.Settings)
    )

    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF142536), contentColor = Color.White, tonalElevation = 0.dp, modifier = Modifier.height(72.dp)) {
                listOf(7 to TabItem("Ana sayfa", Icons.Default.Home), 0 to tabs[0], 3 to tabs[3], 5 to tabs[5], 8 to TabItem("Diğer", Icons.Default.Menu)).forEach { (i, item) ->
                    NavigationBarItem(selected = tab == i || (i == 8 && tab in listOf(1,2,4,6)), onClick = { if (i == 8) more = true else tab = i; focusManager.clearFocus() },
                        icon = { Icon(item.icon, item.title, Modifier.size(22.dp)) }, label = { Text(item.title, fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFFFFB77A), selectedTextColor = Color.White, indicatorColor = Color(0xFF34485A), unselectedIconColor = Color(0xFFB8C6D3), unselectedTextColor = Color(0xFFB8C6D3)))
                }
            }
            if (more) AlertDialog(onDismissRequest = { more = false }, title = { Text("Diğer işlemler") }, text = { Column { listOf(1,2,4,6).forEach { i -> TextButton(onClick = { tab = i; more = false }, modifier = Modifier.fillMaxWidth()) { Icon(tabs[i].icon, null); Spacer(Modifier.width(12.dp)); Text(tabs[i].title); Spacer(Modifier.weight(1f)) } } } }, confirmButton = { TextButton(onClick = { more = false }) { Text("Kapat") } })
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) { focusManager.clearFocus() }) {
            when (tab) {
                0 -> WerkbonScreen(state, tabs[tab].title)
                1 -> OzetScreen(state, tabs[tab].title) 
                2 -> AylikRaporScreen(state, tabs[tab].title)
                3 -> ProjectsScreen(state, onChange)
                4 -> ProformaScreen(state, onChange, tabs[tab].title)
                5 -> InvoicesScreen(state, onChange, tabs[tab].title)
                6 -> SettingsScreen(state, onChange, tabs[tab].title)
                7 -> DashboardScreen(state) { tab = it }
            }
        }
    }
}

@Composable
fun TopHeaderCard(title: String) {
    Surface(color = Color(0xFF142536), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ADM TECHNICS", color = Color(0xFFFFB77A), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                Text(title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            }
            Image(painterResource(R.drawable.adm_logo), "ADM Technics", Modifier.width(88.dp).height(50.dp))
        }
    }
}

@Composable
fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(vertical = 5.dp))
}

@Composable
fun Field(label: String, value: String, secret: Boolean = false, onValue: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        onValueChange = onValue, 
        label = { Text(label, fontSize = 11.sp) },
        singleLine = true, 
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedBorderColor = Color.LightGray,
            focusedBorderColor = MaterialTheme.colorScheme.primary
        )
    )
}

@Composable
fun PremiumCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, Color(0xFFE2E8F0)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
fun RowScope.TableHeader(text: String, weight: Float) {
    Text(text = text, modifier = Modifier.weight(weight).padding(horizontal = 4.dp), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
}

@Composable
fun RowScope.TableCell(text: String, weight: Float, fontWeight: FontWeight = FontWeight.Normal, color: Color = Color.Black) {
    Text(text = text, modifier = Modifier.weight(weight).padding(horizontal = 4.dp), fontSize = 12.sp, fontWeight = fontWeight, color = color, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Composable
fun SettingsScreen(state: AppState, onChange: (AppState) -> Unit, title: String) {
    val ctx = LocalContext.current
    var section by remember { mutableStateOf(-1) }
    var newWorker by remember { mutableStateOf("") }
    var newCat by remember { mutableStateOf("") }
    
    // YENİ MÜŞTERİ FORMU İÇİN AYRI DEĞİŞKENLER
    var newCustomerName by remember { mutableStateOf("") }
    var newCustomerStreet by remember { mutableStateOf("") }
    var newCustomerHouseNumber by remember { mutableStateOf("") }
    var newCustomerZipCode by remember { mutableStateOf("") }
    var newCustomerCity by remember { mutableStateOf("") }
    var newCustomerCountry by remember { mutableStateOf("BE") }
    var newCustomerBtw by remember { mutableStateOf("") }
    var newCustomerRate by remember { mutableStateOf("") }

    var editCustomerIndex by remember { mutableStateOf(-1) }
    var editCatIndex by remember { mutableStateOf(-1) }

    val backupFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val inputStream = ctx.contentResolver.openInputStream(uri)
                val backupFile = File(ctx.filesDir, "restored_data.json")
                val outputStream = FileOutputStream(backupFile)
                inputStream?.copyTo(outputStream); inputStream?.close(); outputStream.close()
                BackupManager.restoreData(ctx, backupFile)
                onChange(Store.load(ctx))
                Toast.makeText(ctx, "Yedek geri yüklendi!", Toast.LENGTH_LONG).show()
            } catch (e: Exception) { Toast.makeText(ctx, "Hata: ${e.message}", Toast.LENGTH_LONG).show() }
        }
    }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val inputStream = ctx.contentResolver.openInputStream(uri)
                val logoFile = File(ctx.filesDir, "company_logo.jpg")
                val outputStream = FileOutputStream(logoFile)
                inputStream?.copyTo(outputStream); inputStream?.close(); outputStream.close()
                onChange(state.copy(compLogoPath = logoFile.absolutePath))
            } catch (e: Exception) {}
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        TopHeaderCard(title)

        val sections = listOf("Görünüm", "Billit entegrasyonu", "Veri yedekleme", "Firma bilgilerim", "Firmalar / Müşteriler", "Çalışanlar", "Gider kategorileri")
        if (section == -1) {
            sections.forEachIndexed { i, label ->
                PremiumCard { Row(Modifier.fillMaxWidth().clickable { section = i }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Icon(Icons.Default.KeyboardArrowRight, null) } }
            }
        } else TextButton(onClick = { section = -1 }) { Text("‹ Tüm ayarlar") }
        if (section == 0) PremiumCard {
            Title("Uygulama Tema Rengi")
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                val colors = listOf("blue" to ThemeBlue, "green" to ThemeGreen, "red" to ThemeRed, "orange" to ThemeOrange, "purple" to ThemePurple, "dark" to ThemeDarkGray)
                colors.forEach { (name, color) ->
                    Box(modifier = Modifier.size(32.dp).background(color, CircleShape).clickable { onChange(state.copy(themeName = name)) }.then(if (state.themeName == name) Modifier.border(2.dp, Color.Black, CircleShape) else Modifier))
                }
            }
        }

        if (section == 1) PremiumCard {
            Title("Billit Entegrasyonu")
            Field("Billit API Key", state.billitApiKey, secret = true) { onChange(state.copy(billitApiKey = it)) }
            Field("Party ID", state.billitPartyId) { onChange(state.copy(billitPartyId = it)) }
        }

        if (section == 2) PremiumCard {
            Title("Veri Yedekleme")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { 
                    try {
                        val backupFile = BackupManager.createBackup(ctx)
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", backupFile)
                        val intent = Intent(Intent.ACTION_SEND).apply { type = "application/octet-stream"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        ctx.startActivity(Intent.createChooser(intent, "Yedek Dosyasını Kaydet/Gönder"))
                    } catch (e: Exception) { Toast.makeText(ctx, "Yedekleme hatası", Toast.LENGTH_LONG).show() }
                }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) { Text("Yedekle", fontSize = 12.sp) }
                
                OutlinedButton(onClick = { backupFilePicker.launch("*/*") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) { Text("Geri Yükle", fontSize = 12.sp) }
            }
        }

        // FİRMA BİLGİLERİ GÜNCELLENDİ
        if (section == 3) PremiumCard {
            Title("Firma Bilgileriniz")
            OutlinedButton(onClick = { logoPicker.launch("image/*") }, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (state.compLogoPath.isEmpty()) "Logo Ekle" else "Logoyu Değiştir", fontSize = 12.sp) }
            Spacer(Modifier.height(8.dp))
            Field("Firma Adı", state.compName) { onChange(state.copy(compName = it)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(2f)) { Field("Sokak", state.compStreet) { onChange(state.copy(compStreet = it)) } }
                Box(Modifier.weight(1f)) { Field("Kapı No", state.compHouseNumber) { onChange(state.copy(compHouseNumber = it)) } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Field("Posta Kodu", state.compZipCode) { onChange(state.copy(compZipCode = it)) } }
                Box(Modifier.weight(2f)) { Field("Şehir", state.compCity) { onChange(state.copy(compCity = it)) } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Field("Ülke Kodu", state.compCountry) { onChange(state.copy(compCountry = it)) } }
                Box(Modifier.weight(2f)) { Field("BTW", state.compBtw) { onChange(state.copy(compBtw = it)) } }
            }
            Field("E-posta", state.compEmail) { onChange(state.copy(compEmail = it)) }
            Field("GSM", state.compGsm) { onChange(state.copy(compGsm = it)) }
            Field("IBAN", state.compIban) { onChange(state.copy(compIban = it)) }
            Field("BIC", state.compBic) { onChange(state.copy(compBic = it)) }
        }

        // MÜŞTERİ FORMU GÜNCELLENDİ
        if (section == 4) PremiumCard {
            Title("Firmalar / Müşteriler")
            state.customers.forEachIndexed { i, c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { 
                        Text(c.name, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        Text("${c.street} ${c.houseNumber}, ${c.zipCode} ${c.city}", fontSize = 11.sp, color = Color.Gray)
                        Text("${c.btw} | Ücret: €${fmt(c.rate)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) 
                    }
                    TextButton(onClick = { 
                        newCustomerName = c.name
                        newCustomerStreet = c.street
                        newCustomerHouseNumber = c.houseNumber
                        newCustomerZipCode = c.zipCode
                        newCustomerCity = c.city
                        newCustomerCountry = c.country
                        newCustomerBtw = c.btw
                        newCustomerRate = fmt(c.rate)
                        editCustomerIndex = i 
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Düzenle", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp) }
                    TextButton(onClick = { onChange(state.copy(customers = state.customers.toMutableList().also { it.removeAt(i) })) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sil", color = MaterialTheme.colorScheme.error, fontSize = 11.sp) }
                }
                Divider(color = Color.LightGray.copy(alpha=0.5f))
            }
            Spacer(Modifier.height(8.dp))
            Field("Yeni Firma Adı", newCustomerName) { newCustomerName = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(2f)) { Field("Sokak", newCustomerStreet) { newCustomerStreet = it } }
                Box(Modifier.weight(1f)) { Field("Kapı No", newCustomerHouseNumber) { newCustomerHouseNumber = it } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Field("Posta Kodu", newCustomerZipCode) { newCustomerZipCode = it } }
                Box(Modifier.weight(2f)) { Field("Şehir", newCustomerCity) { newCustomerCity = it } }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { Field("Ülke Kodu", newCustomerCountry) { newCustomerCountry = it } }
                Box(Modifier.weight(2f)) { Field("BTW Numarası", newCustomerBtw) { newCustomerBtw = it } }
            }
            Field("Saatlik Ücret (€)", newCustomerRate) { newCustomerRate = it }
            
            Button(onClick = { 
                if (newCustomerName.isNotBlank()) { 
                    val rate = newCustomerRate.replace(',', '.').toDoubleOrNull() ?: 46.61
                    if (editCustomerIndex >= 0) {
                        val updated = state.customers.toMutableList()
                        updated[editCustomerIndex] = Customer(newCustomerName.trim(), newCustomerStreet.trim(), newCustomerHouseNumber.trim(), newCustomerZipCode.trim(), newCustomerCity.trim(), newCustomerCountry.trim(), newCustomerBtw.trim(), rate)
                        val oldName = state.customers[editCustomerIndex].name
                        val newName = updated[editCustomerIndex].name
                        val updatedProjects = state.projects.map { project ->
                            if (project.customerName == oldName) project.copy(customerName = newName) else project
                        }
                        onChange(state.copy(customers = updated, projects = updatedProjects))
                        editCustomerIndex = -1
                    } else {
                        onChange(state.copy(customers = state.customers + Customer(newCustomerName.trim(), newCustomerStreet.trim(), newCustomerHouseNumber.trim(), newCustomerZipCode.trim(), newCustomerCity.trim(), newCustomerCountry.trim(), newCustomerBtw.trim(), rate)))
                    }
                    newCustomerName = ""; newCustomerStreet = ""; newCustomerHouseNumber = ""; newCustomerZipCode = ""; newCustomerCity = ""; newCustomerCountry = "BE"; newCustomerBtw = ""; newCustomerRate = ""
                } 
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) { Text(if (editCustomerIndex >= 0) "Firmayı Güncelle" else "Firmayı Kaydet", fontSize = 13.sp) }
        }

        if (section == 5) PremiumCard {
            Title("Çalışanlar ve Saatlik Ücretler")
            state.workers.forEachIndexed { i, w ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(w.name, Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    OutlinedTextField(
                        value = fmt(w.rate), 
                        onValueChange = { v -> 
                            val cleanValue = v.replace(',', '.')
                            if (cleanValue.isEmpty() || cleanValue.matches(Regex("^\\d*\\.?\\d*$"))) {
                                val nr = cleanValue.toDoubleOrNull() ?: 0.0
                                onChange(state.copy(workers = state.workers.toMutableList().also { l -> l[i] = w.copy(rate = nr) })) 
                            }
                        }, 
                        modifier = Modifier.width(80.dp), 
                        singleLine = true, shape = RoundedCornerShape(12.dp), 
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp), 
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    if (state.workers.size > 1) { TextButton(onClick = { onChange(state.copy(workers = state.workers.toMutableList().also { l -> l.removeAt(i) })) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sil", color = MaterialTheme.colorScheme.error, fontSize = 11.sp) } }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = newWorker, onValueChange = { newWorker = it }, label = { Text("Yeni çalışan", fontSize=11.sp) }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp))
                Spacer(Modifier.width(8.dp))
                Button(onClick = { 
                    if (newWorker.isNotBlank()) { 
                        onChange(state.copy(workers = state.workers + Worker(newWorker.trim(), 20.0)))
                        newWorker = "" 
                    } 
                }, shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 48.dp)) { Text("Ekle", fontSize = 12.sp) }
            }
        }

        if (section == 6) PremiumCard {
            Title("Gider / Malzeme Kategorileri")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = newCat, onValueChange = { newCat = it }, label = { Text("Yeni kategori", fontSize = 11.sp) }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 13.sp))
                Spacer(Modifier.width(8.dp))
                Button(onClick = { 
                    if (newCat.isNotBlank()) { 
                        if (editCatIndex >= 0) {
                            val updated = state.categories.toMutableList()
                            updated[editCatIndex] = newCat.trim()
                            onChange(state.copy(categories = updated))
                            editCatIndex = -1
                        } else {
                            if (!state.categories.contains(newCat.trim())) onChange(state.copy(categories = state.categories + newCat.trim()))
                        }
                        newCat = "" 
                    } 
                }, shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 48.dp)) { Text(if (editCatIndex >= 0) "Güncelle" else "Ekle", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(8.dp))
            state.categories.forEachIndexed { i, c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("• $c", Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(onClick = { newCat = c; editCatIndex = i }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Düzenle", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp) }
                    if (state.categories.size > 1) { TextButton(onClick = { onChange(state.copy(categories = state.categories.toMutableList().also { l -> l.removeAt(i) })) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sil", color = MaterialTheme.colorScheme.error, fontSize = 11.sp) } }
                }
            }
        }
    }
}
