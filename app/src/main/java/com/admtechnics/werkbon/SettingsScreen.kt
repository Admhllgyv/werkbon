package com.admtechnics.werkbon

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.admtechnics.werkbon.ui.theme.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(state: AppState, onChange: (AppState) -> Unit, title: String, onRestored: (() -> Unit)? = null,
                   portalConnection: Boolean = false) {
    val ctx = LocalContext.current
    val registrationScope=rememberCoroutineScope()
    var registrationBusy by remember{mutableStateOf(false)}
    var registrationNotice by remember{mutableStateOf("")}
    val backupStatus by remember(ctx) { BackupManager.observe(ctx) }.collectAsState()
    var section by rememberSaveable { mutableStateOf(if(portalConnection)18 else -1) }
    var editingCustomer by remember { mutableStateOf<Int?>(null) }
    var editingWorker by remember { mutableStateOf<Int?>(null) }
    var restoreWorkers by remember{mutableStateOf(false)}
    var restoreWorker by remember{mutableStateOf<Worker?>(null)}
    var rosterError by remember{mutableStateOf("")}
    var profileName by rememberSaveable{mutableStateOf<String?>(null)}
    var reminderUser by rememberSaveable{mutableStateOf<String?>(null)}
    var editingCategory by rememberSaveable { mutableStateOf<Int?>(null) }
    var deletingCustomer by remember { mutableStateOf<Int?>(null) }
    var deletingCategory by remember { mutableStateOf<Int?>(null) }
    var customerSearch by remember { mutableStateOf("") }
    var fromConnections by rememberSaveable{mutableStateOf(false)}
    fun backSection() { section = when { section==16->{profileName=null;5}; section==17->{reminderUser=null;16}; section in 14..15||section==18 -> 13; section==9&&profileName!=null->16; section in 9..11 -> if(fromConnections)13 else 5; section == 12 -> 1; else -> -1 } }
    BackHandler(enabled = section != -1) { backSection() }
    val sectionTitles = listOf("Tema ayarları", "Billit entegrasyonu", "Yedekleme", "Firma bilgilerim", "Müşteri firmaları", "Çalışanlar", "Gider kategorileri", "Müşteri ücretleri", "Uygulama bilgisi", "Hesaplar ve senkronizasyon", "WhatsApp hatırlatma saatleri", "WhatsApp sekreteri", "Test kayıtları","Bağlantılar","Timewax bağlantısı","Bestelling e-postaları","Çalışan kartı","Kişisel hatırlatma saatleri","Ekip portalı")

    key(section,profileName,reminderUser){
    AdmScreen {
        if (section == -1) {
            AdmCard(padding = 0.dp) {
                AdmListRow("Firma bilgilerim", "Adres, iletişim, banka ve logo", Icons.Default.Badge, onClick = { section = 3 })
                AdmDivider()
                AdmListRow("Çalışanlar", "Ücretler, hesaplar, WhatsApp ve senkronizasyon", Icons.Default.Groups, onClick = { section = 5 })
                AdmDivider()
                AdmListRow("Müşteri firmaları", "Müşteri bilgileri, yıllık anlaşmalar ve proforma", Icons.Default.Business, onClick = { section = 4 })
                AdmDivider()
                AdmListRow("Gider kategorileri", "Malzeme, ulaşım ve diğer giderler", Icons.Default.Category, onClick = { section = 6 })
                AdmDivider()
                AdmListRow("Tema ayarları", "Uygulama rengi ve görünümü", Icons.Default.Palette, onClick = { section = 0 })
            }
            AdmCard(padding = 0.dp) {
                AdmListRow("Bağlantılar","Portal, Timewax, posta ve WhatsApp",Icons.Default.Link,onClick={section=13;fromConnections=true})
                AdmDivider()
                AdmListRow("Yedekleme", when {
                    backupStatus.localError.isNotBlank() || backupStatus.externalError.isNotBlank() -> "Yedekleme durumunu kontrol edin"
                    backupStatus.running -> "Yedek hazırlanıyor…"
                    backupStatus.lastLocalAt == 0L -> "Otomatik yedek ve ikinci kopyayı ayarlayın"
                    backupStatus.externalConfigured -> "Otomatik yedek ve seçili klasöre ikinci kopya"
                    else -> "Yerel yedek hazır · ikinci kopya klasörü seçin"
                }, Icons.Default.Backup, onClick = { section = 2 })
                AdmDivider()
                AdmListRow("Billit entegrasyonu", "Bağlantı ve fatura ayarları", Icons.Default.ReceiptLong, onClick = { section = 1 })
                AdmDivider()
                AdmListRow("Uygulama bilgisi", "Sürüm ${BuildConfig.VERSION_NAME}", Icons.Default.Info, onClick = { section = 8 })
            }
            Text("ADM TECHNICS · Çalışma alanınız", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 5.dp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { backSection() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, when { section==9&&profileName!=null||section==17 -> "Çalışan kartına dön"; section==16 -> "Çalışanlara dön"; section in 9..11 -> if(fromConnections)"Bağlantılara dön" else "Çalışan ayarlarına dön"; section in 14..15||section==18 -> "Bağlantılara dön"; section == 12 -> "Billit ayarlarına dön"; else -> "Tüm ayarlar" }, tint = MaterialTheme.colorScheme.primary) }
                Text(if(section==16)profileName?:"Çalışan kartı" else if(section==9&&profileName!=null)"Web hesabı · "+profileName else sectionTitles[section], style = MaterialTheme.typography.titleMedium)
            }
            when (section) {
                13 -> {
                    val session=remember{runCatching{TeamCredentials.load(ctx)}.getOrNull()}
                    val mail by BestellingInbox.snapshot.collectAsState()
                    val sync by TeamForegroundSync.status.collectAsState()
                    AdmCard(padding=0.dp){
                        AdmListRow("Ekip portalı",session?.url?:"Bağlı değil",Icons.Default.Language,onClick={profileName=null;fromConnections=true;section=18})
                        AdmDivider()
                        AdmListRow("Timewax","Salt okunur planlama ve kişi erişimleri",Icons.Default.CalendarToday,onClick={section=14})
                        AdmDivider()
                        AdmListRow("Bestelling e-postaları",if(mail.configured)"Posta bağlantısı tanımlı" else "Bağlantı doğrulanmadı",Icons.Default.Mail,onClick={section=15})
                        AdmDivider()
                        AdmListRow("WhatsApp sekreteri","Yönetici bildirimleri ve mesajlar",Icons.Default.Chat,onClick={fromConnections=true;section=11})
                        AdmDivider()
                        AdmListRow("Senkronizasyon",if(TeamRestoreGate.paused(ctx))"Geri yükleme sonrası duraklatıldı" else if(sync.checkedAt>0)"Son sunucu kontrolü mevcut" else "Bağlantı doğrulanmadı",Icons.Default.Sync,onClick={profileName=null;fromConnections=true;section=9})
                    }
                }
                14 -> TeamTimewaxStatusPanel(remember{runCatching{TeamCredentials.load(ctx)}.getOrNull()},currentWorkers=state.workers.filter{it.profile.active}.map{it.name}.toSet())
                15 -> {
                    val mail by BestellingInbox.snapshot.collectAsState()
                    val scope=rememberCoroutineScope()
                    AdmCard{
                        AdmSection("Bestelling e-postaları",Icons.Default.Mail)
                        Text(if(mail.configured)"Salt okunur posta bağlantısı tanımlı" else "Gmail bağlantısı sunucuda doğrulanmalı.")
                        Text(mail.candidates.size.toString()+" aday · Kesin eşleşme ve onay Faturalar ekranında yapılır.",style=MaterialTheme.typography.bodySmall)
                        if(mail.message.isNotBlank())FinanceNotice(mail.message,true)
                        AdmAction("Posta durumunu yenile",{scope.launch{BestellingInbox.refresh(ctx)}},icon=Icons.Default.Refresh,enabled=!mail.busy)
                    }
                }
                16 -> state.workers.singleOrNull{it.name==profileName}?.let{person->
                    if(registrationNotice.isNotBlank())FinanceNotice(registrationNotice)
                    if(registrationBusy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    else WorkerProfileCard(state,person,onSave={updated->
                        // Unused local-only profiles can be removed. Linked or historical
                        // identities remain hidden in the archive for history and revocation.
                        val workers = if(TeamStaffRoster.canRemoveUnused(ctx,updated))
                            state.workers.filterNot{it.name==updated.name}
                        else state.workers.map { if(it.name==updated.name)updated else it }
                        onChange(state.copy(workers=workers))
                        if(!updated.profile.active){profileName=null;section=5}
                    },onPay={editingWorker=state.workers.indexOf(person)},onLink={fromConnections=false;section=9},onReminders={id->reminderUser=id;section=17},
                        onRestoreArchived={old->restoreWorker=old})
                }?:AdmEmpty("Çalışan bulunamadı","Çalışan listesine dönerek yeniden seçin.",Icons.Default.PersonOutline)
                17 -> reminderUser?.let{TeamReminderSchedulePanel(onlyUserId=it,currentWorkers=state.workers)}?:AdmEmpty("Hesap seçilmedi","Çalışan kartına dönerek yeniden seçin.",Icons.Default.Schedule)
                18 -> TeamSettings(state,initialPage=4,connectionOnly=true)
                9 -> TeamSettings(state, initialPage = 4,focusWorker=profileName)
                10 -> TeamReminderSchedulePanel(currentWorkers=state.workers)
                11 -> TeamWhatsAppPanel()
                0 -> ThemeSettings(state, onChange)
                1 -> {
                    BillitSettings(state, onChange)
                    BillitLivePanel(state)
                    AdmCard(padding=0.dp) {
                        AdmListRow("Test kayıtları", "Test faturalarını ve proformaları güvenle arşivle", Icons.Default.Inventory2, onClick={section=12})
                    }
                }
                12 -> TestArchivePanel(state,onChange)
                2 -> BackupScreen { if (onRestored != null) onRestored() else onChange(Store.load(ctx)) }
                3 -> CompanySettings(state, onChange)
                4 -> {
                    AdmAction("Yeni müşteri ekle", { editingCustomer = -1 }, Modifier.fillMaxWidth(), Icons.Default.Add)
                    AdmField("", customerSearch, { customerSearch = it }, icon = Icons.Default.Search, placeholder = "Firma adı veya BTW ara…")
                    AdmCard(padding = 0.dp) {
                        val filtered = state.customers.withIndex().filter {
                            it.value.name.contains(customerSearch, true) || it.value.btw.contains(customerSearch, true) || it.value.city.contains(customerSearch, true)
                        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.value.name })
                        if (filtered.isEmpty()) AdmEmpty("Müşteri bulunamadı", "Yeni bir müşteri ekleyebilir veya aramanızı değiştirebilirsiniz.", Icons.Default.Business)
                        filtered.forEachIndexed { index, item ->
                            if (index > 0) AdmDivider()
                            val year = currentBillingYear()
                            AdmListRow(item.value.name, "${item.value.btw} · ${item.value.city}\n$year · ${money(billingRate(item.value, year))} / sa", Icons.Default.Business,
                                onClick = { editingCustomer = item.index })
                        }
                    }
                    Text("Ücretler ve yıllık anlaşmalar müşteri kartında düzenlenir. Çalışma yılına göre doğru ücret kullanılır.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                5 -> {
                    AdmAction("Çalışan ekle", { editingWorker = -1 }, Modifier.fillMaxWidth(), Icons.Default.PersonAdd)
                    if(state.workers.any{!it.profile.active})AdmAction("Eski çalışanı geri aç",{restoreWorkers=true;rosterError=""},icon=Icons.Default.History,primary=false)
                    if(rosterError.isNotBlank())FinanceNotice(rosterError,true)
                    AdmCard(padding = 0.dp) {
                        val people=state.workers.filter{it.profile.active}
                        if (people.isEmpty()) AdmEmpty("Henüz çalışan yok", "İlk çalışanınızı ekleyin.", Icons.Default.Groups)
                        people.forEachIndexed { index, worker ->
                            if (index > 0) AdmDivider()
                            AdmListRow(worker.name, (if(worker.profile.active)"Aktif · " else "Pasif · ")+WorkerPay.kind(worker,java.time.LocalDate.now()).label+" · "+(WorkerPay.at(worker,java.time.LocalDate.now())?.let{t->if(t.kind.hourly)money(t.hourlyRate)+" / saat" else if(t.salaryEnabled)money(t.monthly)+" / ay" else "Maaş kapalı"}?:money(worker.rate)+" / saat"), Icons.Default.PersonOutline, onClick = { registrationNotice="";profileName=worker.name;section=16 })
                        }
                    }
                    AdmSection("Çalışan hesapları ve iletişim", Icons.Default.Groups)
                    AdmCard(padding = 0.dp) {
                        AdmListRow("Portal senkronizasyonu", "Bağlı hesaplar otomatik eşitlenir", Icons.Default.Sync, onClick = { profileName=null;fromConnections=false;section = 9 })
                        AdmDivider()
                        AdmListRow("WhatsApp hatırlatma saatleri", "Standart düzen ve kişiye özel saatler", Icons.Default.Schedule, onClick = { fromConnections=false;section = 10 })
                        AdmDivider()
                        AdmListRow("WhatsApp sekreteri", "Bağlantı ve mesaj tanılama durumu", Icons.Default.Chat, onClick = { fromConnections=false;section = 11 })
                    }
                }
                6 -> {
                    AdmAction("Kategori ekle", { editingCategory = -1 }, Modifier.fillMaxWidth(), Icons.Default.Add)
                    AdmCard(padding = 0.dp) {
                        state.categories.forEachIndexed { index, category ->
                            if (index > 0) AdmDivider()
                            AdmListRow(category, "Gider / malzeme", Icons.Default.Category, onClick = { editingCategory = index })
                        }
                    }
                }
                8 -> AdmCard {
                    Image(painterResource(R.drawable.adm_logo), "ADM Technics", Modifier.align(Alignment.CenterHorizontally).width(160.dp).height(90.dp))
                    Text("Werkbon · ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.align(Alignment.CenterHorizontally))
                    Text("Haftalık çalışmalar, projeler, proformalar ve faturalar tek çalışma alanında.", style = MaterialTheme.typography.bodyMedium)
                    AdmDivider()
                    AdmListRow("Ortak tasarım sistemi", "Sabit başlık, ortak bileşenler ve sekiz doğrudan sekme", Icons.Default.Dashboard)
                    AdmListRow("Billit ortamları", "Sandbox ve ayrı doğrulanan canlı bağlantı", Icons.Default.ReceiptLong)
                }
            }
        }
    }
    }
    editingCustomer?.let { index ->
        val original = state.customers.getOrNull(index)
        CustomerEditor(original, state.customers.filterIndexed { i, _ -> i != index }, { editingCustomer = null }, onSave = { customer ->
            val updated = state.customers.toMutableList()
            if (index in updated.indices) updated[index] = customer else updated.add(customer)
            val projects = if (original != null && original.name != customer.name)
                state.projects.map { if (it.customerName == original.name) it.copy(customerName = customer.name) else it } else state.projects
            onChange(state.copy(customers = updated, projects = projects)); editingCustomer = null
        }, onDelete = if (original != null) ({ editingCustomer = null; deletingCustomer = index }) else null)
    }
    if(restoreWorkers)AdmSheet("Eski çalışanı geri aç",{restoreWorkers=false},"Geçmiş kayıtlar korunur"){
        Text("Aynı kişi yeniden çalışıyorsa eski kaydını kullanın. Yeni bir isimle ikinci hesap açmak gerekmez. Portal hesabı kapalıysa çalışan kartından yeni şifreyle açın.",style=MaterialTheme.typography.bodySmall)
        state.workers.filter{!it.profile.active}.forEach{old->
            AdmListRow(old.name,WorkerPay.kind(old,java.time.LocalDate.now()).label,Icons.Default.PersonOutline,onClick={restoreWorker=old;restoreWorkers=false})
        }
    }
    restoreWorker?.let{old->
        val duplicate=state.workers.singleOrNull{it.name==profileName&&it.profile.active&&it.name!=old.name}
        val canDiscard=duplicate!=null&&TeamStaffRoster.canRemoveUnused(ctx,TeamStaffRoster.retire(duplicate,null))
        AdmConfirm("Eski çalışanı geri aç",
            old.name+" geçmişiyle yeniden etkinleştirilecek. Portal şifresi ayrı açılır."+
                if(canDiscard)" Kullanılmamış yeni çalışan kaydı kaldırılacak." else " Diğer çalışan kayıtları değişmeyecek.",
            "Geri aç",{
                try{
                    val latest=state.workers.singleOrNull{it.name==old.name&&!it.profile.active}?:error("Çalışan kaydı değişti.")
                    val list=if(canDiscard)state.workers.filterNot{it.name==duplicate?.name}else state.workers
                    onChange(state.copy(workers=WorkerPay.updateCurrentWorker(list,TeamStaffRoster.reactivate(latest),java.time.LocalDate.now())))
                    profileName=latest.name;section=16;registrationNotice="Eski çalışan geri açıldı. Portal hesabını kontrol edin."
                }catch(e:Exception){rosterError=e.message?:"Çalışan geri açılamadı.";registrationNotice=rosterError;section=5;profileName=null}
                restoreWorker=null
            },{restoreWorker=null})
    }
    editingWorker?.let { index ->
        fun saveWorker(worker:Worker){
            val updated=WorkerPay.updateCurrentWorker(state.workers,worker,java.time.LocalDate.now())
            onChange(state.copy(workers=updated));editingWorker=null
            if(index<0){profileName=worker.name;section=16}
        }
        WorkerPayEditor(state.workers.getOrNull(index),state.workers.filterIndexed{i,_->i!=index},{editingWorker=null},
            country=state.compCountry,onCreate={worker,username,password->
                registrationNotice=""
                saveWorker(worker)
                if(username.isNotBlank()){
                    registrationBusy=true
                    registrationScope.launch {
                        try{
                            val session=TeamCredentials.load(ctx)?:error("Portal bağlantısı yok. Çalışan APK'ya kaydedildi; web hesabını çalışan kartından oluşturun.")
                            TeamCatalogSync.createEmployeeAccount(ctx,session,worker.name,username,password,worker.profile.phone)
                            registrationNotice="Çalışan ve portal hesabı oluşturuldu."
                            runCatching{TeamCatalogSync.synchronize(ctx,Store.load(ctx))}
                        }catch(e:kotlinx.coroutines.CancellationException){throw e}
                        catch(e:Exception){registrationNotice=e.message?:"Çalışan kaydedildi. Portal hesabının durumunu karttan kontrol edin."}
                        finally{registrationBusy=false}
                    }
                }
            },onSave=::saveWorker)
    }
    editingCategory?.let { index ->
        var name by rememberSaveable(index) { mutableStateOf(state.categories.getOrNull(index).orEmpty()) }
        val value = name.trim()
        val duplicate = state.categories.withIndex().any { it.index != index && it.value.equals(value,true) }
        AdmSheet(if (index < 0) "Kategori ekle" else "Gider kategorisi", { editingCategory = null }) {
            AdmField("Kategori adı", name, { name = it })
            if (duplicate) Text("Bu kategori zaten var.", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
            AdmAction("Kaydet", {
                val list = state.categories.toMutableList()
                if (index in list.indices) list[index] = value else list.add(value)
                onChange(state.copy(categories = list)); editingCategory = null
            }, Modifier.fillMaxWidth(), Icons.Default.Check, enabled = value.isNotBlank() && !duplicate)
            if (index >= 0 && state.categories.size > 1) TextButton(onClick = { editingCategory = null; deletingCategory = index }, modifier = Modifier.fillMaxWidth()) {
                Text("Kategoriyi sil", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    deletingCustomer?.let { index ->
        val item = state.customers.getOrNull(index)
        if (item != null) {
            val used = state.projects.any { it.customerName == item.name }
            AdmConfirm(if (used) "Müşteri projelere bağlı" else "Müşteriyi sil", if (used) "${item.name} için kayıtlı projeler var. Önce bu projelerin müşteri bağlantısını güncelleyin." else "${item.name} müşteri listesinden kaldırılacak. Geçmiş faturalar korunur.",
                if (used) "Tamam" else "Sil", {
                    if (!used) onChange(state.copy(customers = state.customers.filterIndexed { i, _ -> i != index }))
                    deletingCustomer = null
                }, { deletingCustomer = null }, destructive = !used)
        }
    }
    deletingCategory?.let { index ->
        AdmConfirm("Kategoriyi sil", "Kategori listeden kaldırılacak. Önceki gider kayıtları korunur.", "Sil", {
            onChange(state.copy(categories = state.categories.filterIndexed { i, _ -> i != index })); deletingCategory = null
        }, { deletingCategory = null }, true)
    }
}

@Composable
private fun BillitSettings(state: AppState, onChange: (AppState) -> Unit) {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf(state.billitApiKey) }
    var party by remember { mutableStateOf(state.billitPartyId) }
    AdmCard {
        AdmSection("Billit bağlantısı", Icons.Default.ReceiptLong)
        Text("Sandbox · Test ortamı", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        AdmField("API anahtarı", key, { key = it }, icon = Icons.Default.Key, secret = true)
        AdmField("Party ID", party, { party = it }, icon = Icons.Default.Business, keyboardType = KeyboardType.Number)
        AdmAction("Bağlantı bilgilerini kaydet", { onChange(state.copy(billitApiKey = key.trim(), billitPartyId = party.trim())); toast(ctx, "Billit bilgileri kaydedildi.") },
            Modifier.fillMaxWidth(), Icons.Default.Check)
    }
}

@Composable
private fun CompanySettings(state: AppState, onChange: (AppState) -> Unit) {
    val ctx = LocalContext.current
    var draft by remember { mutableStateOf(state) }
    var pendingLogo by remember { mutableStateOf<File?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching {
            val logoFile = File(ctx.cacheDir, "logo_selection_${UUID.randomUUID()}.img")
            ctx.contentResolver.openInputStream(uri)?.use { input -> logoFile.outputStream().use { input.copyTo(it) } } ?: error("Görsel okunamadı")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(logoFile.absolutePath, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Desteklenen bir PNG veya JPG görseli seçin." }
            pendingLogo?.delete()
            pendingLogo = logoFile
            draft = draft.copy(compLogoPath = logoFile.absolutePath)
        }.onFailure { toast(ctx, "Logo eklenemedi: ${it.message}") }
    }
    AdmCard {
        AdmSection("Firma kimliği", Icons.Default.Business)
        CompanyLogoPreview(draft.compLogoPath, pendingLogo != null)
        AdmAction(if (draft.compLogoPath.isBlank()) "Firma logosu ekle" else "Firma logosunu değiştir", { picker.launch("image/*") },
            Modifier.fillMaxWidth(), Icons.Default.AddPhotoAlternate, primary = false)
        AdmField("Firma adı", draft.compName, { draft = draft.copy(compName = it) }, icon = Icons.Default.Business)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmField("Sokak", draft.compStreet, { draft = draft.copy(compStreet = it) }, Modifier.weight(2f))
            AdmField("Kapı no", draft.compHouseNumber, { draft = draft.copy(compHouseNumber = it) }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmField("Posta kodu", draft.compZipCode, { draft = draft.copy(compZipCode = it) }, Modifier.weight(1f))
            AdmField("Şehir", draft.compCity, { draft = draft.copy(compCity = it) }, Modifier.weight(2f))
        }
        Picker("Adres ülkesi", draft.compCountry, listOf("BE", "NL", "DE", "FR", "LU", "TR"), { draft = draft.copy(compCountry = it) }, Modifier.fillMaxWidth())
        AdmField("BTW numarası", draft.compBtw, { draft = draft.copy(compBtw = it) }, icon = Icons.Default.Numbers)
    }
    AdmCard {
        AdmSection("İletişim ve banka", Icons.Default.AccountBalance)
        AdmField("E-posta", draft.compEmail, { draft = draft.copy(compEmail = it) }, icon = Icons.Default.AlternateEmail, keyboardType = KeyboardType.Email)
        AdmField("Telefon", draft.compGsm, { draft = draft.copy(compGsm = it) }, icon = Icons.Default.Phone, keyboardType = KeyboardType.Phone)
        AdmField("IBAN", draft.compIban, { draft = draft.copy(compIban = it) }, icon = Icons.Default.AccountBalance)
        AdmField("BIC", draft.compBic, { draft = draft.copy(compBic = it) }, icon = Icons.Default.Tag)
    }
    AdmAction("Firma bilgilerini kaydet", {
        runCatching {
            DataFiles.withLock {
                val source = pendingLogo
                val path = if (source != null) {
                    val relative = "logos/${UUID.randomUUID()}.img"
                    DataFiles.write(ctx, relative) { output -> source.inputStream().use { it.copyTo(output) } }
                    DataFiles.resolve(ctx, relative).absolutePath
                } else draft.compLogoPath
                onChange(state.copy(compName = draft.compName.trim(), compStreet = draft.compStreet.trim(), compHouseNumber = draft.compHouseNumber.trim(),
                    compZipCode = draft.compZipCode.trim(), compCity = draft.compCity.trim(), compCountry = draft.compCountry,
                    compBtw = draft.compBtw.trim(), compEmail = draft.compEmail.trim(), compGsm = draft.compGsm.trim(),
                    compIban = draft.compIban.trim(), compBic = draft.compBic.trim(), compLogoPath = path))
                draft = draft.copy(compLogoPath = path)
                pendingLogo?.delete(); pendingLogo = null
            }
            toast(ctx, "Firma bilgileri kaydedildi.")
        }.onFailure { toast(ctx, "Firma bilgileri kaydedilemedi: ${it.message}") }
    }, Modifier.fillMaxWidth(), Icons.Default.Check, enabled = draft.compName.isNotBlank())
}

@Composable
private fun CompanyLogoPreview(path: String, pending: Boolean) {
    val bitmap = remember(path) {
        if (path.isBlank()) null else runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 600) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(Modifier.size(100.dp, 72.dp), shape = RoundedCornerShape(12.dp), color = Color.White,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            if (bitmap != null) Image(bitmap, "Seçili firma logosu", Modifier.padding(8.dp), contentScale = ContentScale.Fit)
            else Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Image, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(if (pending) "Yeni logo seçildi" else if (bitmap != null) "Kayıtlı firma logonuz" else "Firma logosu", style = MaterialTheme.typography.titleSmall)
            Text(if (pending) "Uygulamak için firma bilgilerini kaydedin." else if (bitmap != null) "PDF belgelerinde kullanılan görsel." else if (path.isNotBlank()) "Dosya bulunamadı. Logonuzu yeniden seçebilirsiniz." else "PDF belgeleri için bir logo seçin.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CustomerEditor(original: Customer?, others: List<Customer>, onDismiss: () -> Unit,
                           onSave: (Customer) -> Unit, onDelete: (() -> Unit)?) {
    val ctx = LocalContext.current
    var draft by remember(original) { mutableStateOf(original ?: Customer(name = "", btw = "")) }
    var rate by remember(original) { mutableStateOf(original?.rate?.let { fmt(it) } ?: fmt(draft.rate)) }
    var agreements by remember(original) { mutableStateOf(draft.agreements.map(AgreementDraft::from)) }
    var error by remember { mutableStateOf("") }
    AdmSheet(if (original == null) "Yeni müşteri" else "Müşteri düzenle", onDismiss, "Adres, ücret ve anlaşmalar") {
        AdmCard {
            AdmField("Firma adı", draft.name, { draft = draft.copy(name = it); error = "" }, icon = Icons.Default.Business)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdmField("Sokak", draft.street, { draft = draft.copy(street = it) }, Modifier.weight(2f))
                AdmField("Kapı no", draft.houseNumber, { draft = draft.copy(houseNumber = it) }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AdmField("Posta kodu", draft.zipCode, { draft = draft.copy(zipCode = it) }, Modifier.weight(1f))
                AdmField("Şehir", draft.city, { draft = draft.copy(city = it) }, Modifier.weight(2f))
            }
            Picker("Adres ülkesi", draft.country, listOf("BE", "NL", "DE", "FR", "LU", "TR"), { draft = draft.copy(country = it) }, Modifier.fillMaxWidth())
            Text("Adres ülkesi ile BTW ülke kodu farklı olabilir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AdmField("BTW numarası", draft.btw, { draft = draft.copy(btw = it) }, icon = Icons.Default.Numbers)
            AdmField("Standart saatlik ücret (€)", rate, { rate = it; error = "" }, icon = Icons.Default.Payments, keyboardType = KeyboardType.Decimal)
            Text("O yıl için ayrı anlaşma yoksa standart ücret kullanılır.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        CustomerAgreementFields(agreements, rate) { updated -> agreements = updated; error = "" }
        AdmCard {
            AdmSection("Müşteri iş akışı", Icons.Default.Settings)
            Row(Modifier.fillMaxWidth().toggleable(value = draft.proformaRequired, role = Role.Checkbox,
                onValueChange = { draft = draft.copy(proformaRequired = it) }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Checkbox(checked = draft.proformaRequired, onCheckedChange = null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Proforma onayı gerekli", style = MaterialTheme.typography.titleSmall)
                    Text(if (draft.proformaRequired) "Bu müşterinin proformaları onay bekler." else "Proforma gerekmez. Fatura gönderim kontrolü sizde kalır.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            AdmDivider()
            CustomerWorkflowOption("Werkbon imzası gerekli","Bu müşterinin projelerinde şantiye yetkilisinin imzası istenir.",draft.workflow.signatureRequired){
                draft=draft.copy(workflow=draft.workflow.copy(signatureRequired=it))
            }
            AdmDivider()
            CustomerWorkflowOption("Bestelling gerekli","Fatura öncesi sipariş referansını ve tutarını kontrol edin. Manuel istisna mümkündür.",draft.workflow.bestellingRequired){
                draft=draft.copy(workflow=draft.workflow.copy(bestellingRequired=it))
            }
            AdmDivider()
            CustomerWorkflowOption("Bestelling e-posta takibi","Takip açık ve posta bağlantısı kuruluysa Bestellung PDF adayları kontrol edilir.",draft.workflow.bestellingMailTracking){
                draft=draft.copy(workflow=draft.workflow.copy(bestellingMailTracking=it))
            }
            AdmDivider()
            CustomerWorkflowOption("İmza hatırlatması","İmza gereken işlerde WhatsApp hatırlatma tercihi.",draft.workflow.signatureReminder){
                draft=draft.copy(workflow=draft.workflow.copy(signatureReminder=it))
            }
            AdmDivider()
            CustomerWorkflowOption("WhatsApp durum bildirimleri","Düzeltme, imza, Bestellung ve fatura durumu bildirim tercihi.",draft.workflow.whatsappUpdates){
                draft=draft.copy(workflow=draft.workflow.copy(whatsappUpdates=it))
            }
            Text("Yeni imza ve bildirim tercihleri kaydedilir. Site eşitlemesi, posta izleyicisi ve yeni WhatsApp bildirimleri tamamlanmadan otomatik gönderim yapılmaz. Mevcut saat hatırlatma ayarları ayrıdır.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        AdmAction("Müşteriyi kaydet", {
            val parsed = rate.trim().replace(',', '.').toDoubleOrNull()
            error = when {
                draft.name.isBlank() -> "Firma adını girin."
                others.any { it.name.trim().equals(draft.name.trim(), true) } -> "Bu firma adı zaten var. BE / NL ayrımını firma adına ekleyin."
                parsed == null || !parsed.isFinite() || parsed < 0 -> "Geçerli bir saatlik ücret girin."
                else -> ""
            }
            if (error.isBlank()) {
                try {
                    val validAgreements = validatedCustomerAgreements(agreements.map { it.toAgreement() }).sortedBy { it.year }
                    onSave(draft.copy(name = draft.name.trim(), street = draft.street.trim(), houseNumber = draft.houseNumber.trim(),
                        zipCode = draft.zipCode.trim(), city = draft.city.trim(), btw = draft.btw.trim(), rate = parsed!!,
                        agreements = validAgreements))
                } catch (e: IllegalArgumentException) {
                    error = e.message ?: "Anlaşma bilgilerini kontrol edin."
                }
            }
        }, Modifier.fillMaxWidth(), Icons.Default.Check)
        if (onDelete != null) TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) { Text("Müşteriyi sil", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun CustomerWorkflowOption(title:String,detail:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value=checked,role=Role.Checkbox,onValueChange=onChange),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Checkbox(checked=checked,onCheckedChange=null)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(title,style=MaterialTheme.typography.titleSmall)
            Text(detail,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun WorkerEditor(original: Worker?, others: List<Worker>, onDismiss: () -> Unit, onSave: (Worker) -> Unit, onDelete: (() -> Unit)?) {
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var rate by remember { mutableStateOf(original?.rate?.let { fmt(it) } ?: "20") }
    var error by remember { mutableStateOf("") }
    AdmSheet(if (original == null) "Çalışan ekle" else "Çalışan düzenle", onDismiss) {
        if (original == null) AdmField("Çalışan adı", name, { name = it; error = "" }, icon = Icons.Default.PersonOutline)
        else AdmListRow(original.name, "Kayıtlı çalışan", Icons.Default.PersonOutline)
        AdmField("Saatlik ücret (€)", rate, { rate = it; error = "" }, icon = Icons.Default.Payments, keyboardType = KeyboardType.Decimal)
        if (original != null) Text("Geçmiş kayıtlarla bağlantıyı korumak için çalışan adı sabittir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        AdmAction("Kaydet", {
            val parsed = rate.trim().replace(',', '.').toDoubleOrNull()
            error = when {
                name.isBlank() -> "Çalışan adını girin."
                others.any { it.name.equals(name.trim(), true) } -> "Bu çalışan adı zaten var."
                parsed == null || !parsed.isFinite() || parsed < 0 -> "Geçerli bir saatlik ücret girin."
                else -> ""
            }
            if (error.isBlank()) onSave(Worker(name.trim(), parsed!!))
        }, Modifier.fillMaxWidth(), Icons.Default.Check)
        if (onDelete != null) TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) { Text("Çalışanı sil", color = MaterialTheme.colorScheme.error) }
    }
}

private fun toast(ctx: Context, text: String) { Toast.makeText(ctx, text, Toast.LENGTH_LONG).show() }
