package com.admtechnics.werkbon

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun JSONObject.items(name: String): List<JSONObject> = optJSONArray(name)?.let { a ->
    (0 until a.length()).mapNotNull { a.optJSONObject(it) }
}.orEmpty()

private fun leaveStatus(status: String) = when(status) {
    "submitted" -> "Onay bekliyor"
    "approved" -> "Onaylı"
    "rejected" -> "Reddedildi"
    "cancelled" -> "İptal edildi"
    "imported" -> "Werkbon'a aktarıldı"
    else -> status
}
private fun leaveKind(kind: String) = when(kind) {
    "leave" -> "Yıllık izin"
    "sick" -> "Hastalık"
    "off" -> "Çalışılmayan gün"
    else -> "Diğer"
}

private val holidayBe = Color(0xFF355F9F)
private val holidayNl = Color(0xFFAE4B16)
private val dayFormat = DateTimeFormatter.ofPattern("dd MMMM yyyy · EEEE", Locale("tr","TR"))

@Composable
internal fun TeamCalendarPanel(state: AppState) {
    val ctx=LocalContext.current
    val session=remember{TeamCredentials.load(ctx)}
    val holder=rememberSaveableStateHolder()
    var accounts by remember(session){mutableStateOf<List<TimewaxAccount>>(emptyList())}
    var showTimewax by remember(session){mutableStateOf(false)}
    LaunchedEffect(session){
        if(session==null)return@LaunchedEffect
        try{
            accounts=TimewaxAccount.parse(TeamApi(session).json("/api/admin/timewax-access")).filter{it.available}
            showTimewax=accounts.isNotEmpty()
        }catch(e:CancellationException){throw e}
        catch(_:Exception){accounts=emptyList();showTimewax=false}
    }
    if(accounts.isNotEmpty()&&session!=null){
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            AdmAction("Timewax",{showTimewax=true},Modifier.weight(1f).fillMaxHeight(),primary=showTimewax)
            AdmAction("ADM Takvimi",{showTimewax=false},Modifier.weight(1f).fillMaxHeight(),primary=!showTimewax)
        }
    }
    if(showTimewax&&session!=null&&accounts.isNotEmpty())
        holder.SaveableStateProvider("timewax"){TeamTimewaxCalendar(session,accounts)}
    else holder.SaveableStateProvider("adm-calendar"){TeamAdmCalendarPanel(state)}
}

@Composable
private fun TeamAdmCalendarPanel(state: AppState) {
    val ctx = LocalContext.current
    val connection = remember { TeamCredentials.load(ctx) }
    var month by rememberSaveable(stateSaver = ReportMonthSaver) { mutableStateOf(YearMonth.from(mondayOf(WeekNav.year, WeekNav.week))) }
    var country by rememberSaveable { mutableStateOf("Tümü") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val start = month.atDay(1); val end = month.atEndOfMonth()
    var remote by remember(connection,month,refresh) { mutableStateOf<JSONObject?>(null) }
    var loading by remember(connection,month,refresh) { mutableStateOf(connection != null) }
    var error by remember(connection,month,refresh) { mutableStateOf("") }
    val allWork by produceState<List<ReportWork>>(emptyList(), month, refresh, state) {
        value = withContext(Dispatchers.IO) { reportWork(WeekStore.load(ctx)).filter { YearMonth.from(it.date) == month } }
    }
    LaunchedEffect(connection,month,refresh) {
        if (connection == null) return@LaunchedEffect
        try {
            remote = TeamApi(connection).json("/api/admin/calendar?start=$start&end=$end")
            require(remote?.has("leaves") == true && remote?.has("absences") == true) { "Sunucu sürümünü güncelleyin." }
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) { remote = null; error = e.message ?: "Takvim alınamadı." }
        finally { loading = false }
    }
    val leaves = remote?.items("leaves").orEmpty()
    val absences = remote?.items("absences").orEmpty()
    val holidays = remember(month.year) { teamHolidays(month.year) }
    val workByDay = allWork.groupBy { it.date }
    fun onLeave(day: LocalDate) = leaves.filter { it.optString("startDate") <= day.toString() && it.optString("endDate") >= day.toString() }
    fun onHoliday(day: LocalDate) = holidays[day].orEmpty().filter { country == "Tümü" || it.country == country }
    ReportMonthPicker(month) { month = it; selected = null }
    Picker("Resmî tatiller", country, listOf("Tümü","BE","NL"), { country = it })
    AdmCard {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("BE · Belçika", color = holidayBe, fontWeight = FontWeight.Bold)
            Text("NL · Hollanda", color = holidayNl, fontWeight = FontWeight.Bold)
        }
        Text("Çalışma günleri telefondaki Werkbon kayıtlarını; izinler ve çalışılmayan günler ekip sunucusunu gösterir. Tatiller bilgilendirme amaçlıdır; ücretli tatil hakkı ve telafi günleri ayrıca değerlendirilir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (connection == null) Text("Ekip bağlantısı kurulmamış. İzin bilgileri mevcut değil.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        AdmAction("Yenile", { refresh++ }, icon = Icons.Default.Refresh, primary = false, enabled = !loading)
    }
    AdmCard(padding = 8.dp) {
        Row(Modifier.fillMaxWidth()) {
            listOf("Pzt","Sal","Çar","Per","Cum","Cmt","Paz").forEach { label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        val offset = start.dayOfWeek.value - 1
        val count = (offset + month.lengthOfMonth() + 6) / 7
        repeat(count) { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(7) { col ->
                    val n = row * 7 + col - offset + 1
                    if (n !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(72.dp))
                    else {
                        val day = month.atDay(n)
                        val work = workByDay[day].orEmpty()
                        val dayLeaves = onLeave(day)
                        val approved = dayLeaves.count { it.optString("status") == "approved" }
                        val pending = dayLeaves.count { it.optString("status") == "submitted" }
                        val off = absences.count { it.optString("workDate") == day.toString() }
                        val markers = onHoliday(day).map { it.country }.distinct()
                        Surface(Modifier.weight(1f).heightIn(min = 72.dp).clickable { selected = day.toString() },
                            shape = RoundedCornerShape(8.dp),
                            color = if (day == LocalDate.now()) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                            Column(Modifier.padding(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(n.toString(), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                if (work.isNotEmpty()) Text("${work.map { it.entry.worker }.distinct().size} iş", color = MaterialTheme.colorScheme.primary, fontSize = 9.sp)
                                if (approved+off > 0) Text("${approved+off} izin", fontSize = 9.sp)
                                if (pending > 0) Text("$pending bek.", color = MaterialTheme.colorScheme.error, fontSize = 9.sp)
                                if (markers.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    markers.forEach { code ->
                                        Text(code, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 8.sp,
                                            modifier = Modifier.background(if(code=="BE") holidayBe else holidayNl, RoundedCornerShape(3.dp)).padding(horizontal = 2.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    Text("iş: kayıtlı çalışan sayısı · izin: onaylı izin/çalışılmayan gün · bek.: bekleyen izin", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    selected?.let { iso ->
        val day = LocalDate.parse(iso)
        AdmSheet(day.format(dayFormat), { selected = null }) {
            onHoliday(day).forEach { h -> Text("${h.country} · ${h.label}", color = if(h.country=="BE") holidayBe else holidayNl, fontWeight = FontWeight.Bold) }
            val work = workByDay[day].orEmpty()
            AdmSection("Çalışmalar", Icons.Default.Schedule)
            if(work.isEmpty()) Text("Bu gün için telefonda kayıtlı çalışma yok.", style = MaterialTheme.typography.bodySmall)
            else GroupedWorkDays(work)
            AdmSection("İzinler ve çalışılmayan günler", Icons.Default.CalendarToday)
            if(remote == null) Text("Sunucu izin bilgileri alınamadı veya henüz yükleniyor.", style = MaterialTheme.typography.bodySmall)
            else {
                val dayLeaves = onLeave(day)
                val dayOff = absences.filter { it.optString("workDate")==iso }
                if(dayLeaves.isEmpty()&&dayOff.isEmpty()) Text("İzin kaydı yok.", style = MaterialTheme.typography.bodySmall)
                dayLeaves.forEach { row ->
                    AdmListRow(row.optString("workerName"), leaveKind(row.optString("kind"))+" · "+leaveStatus(row.optString("status")), Icons.Default.EventNote)
                }
                dayOff.forEach { row -> AdmListRow(row.optString("workerName"), "Çalışılmayan gün bildirimi", Icons.Default.EventBusy) }
            }
        }
    }
}

@Composable
internal fun TeamWorkerHistory(name: String, first: LocalDate, last: LocalDate) {
    val ctx = LocalContext.current
    val connection = remember { TeamCredentials.load(ctx) }
    var result by remember(connection,name,first,last) { mutableStateOf<JSONObject?>(null) }
    var loading by remember(connection,name,first,last) { mutableStateOf(connection != null) }
    var error by remember(connection,name,first,last) { mutableStateOf("") }
    LaunchedEffect(connection,name,first,last) {
        if(connection == null)return@LaunchedEffect
        try {
            result=TeamApi(connection).json("/api/admin/worker-history?start=$first&end=$last&worker="+Uri.encode(name))
            require(result?.has("linked")==true) { "Sunucu sürümünü güncelleyin." }
        } catch(e:CancellationException){throw e}
        catch(e:Exception){result=null;error=e.message?:"Çalışan geçmişi alınamadı."}
        finally{loading=false}
    }
    AdmSection("İzin ve masraf geçmişi", Icons.Default.History)
    if(connection==null){Text("Ekip sunucusuna bağlanın.",style=MaterialTheme.typography.bodySmall);return}
    if(loading){LinearProgressIndicator(Modifier.fillMaxWidth());return}
    if(error.isNotBlank()){Text(error,color=MaterialTheme.colorScheme.error);return}
    if(result?.optBoolean("linked")!=true){
        Text("Çalışanın web hesabını Ekip → Hesaplar ve senkronizasyon bölümünde eşleştirin ve eşitleyin. İsme göre tahmini bağlantı kurulmaz.",style=MaterialTheme.typography.bodySmall)
        return
    }
    val leaves=result?.items("leaves").orEmpty()
    val receipts=result?.items("receipts").orEmpty()
    if(leaves.isEmpty()) Text("Seçili dönemde izin talebi yok.",style=MaterialTheme.typography.bodySmall)
    else AdmCard(padding=0.dp){
        leaves.forEachIndexed { index,row ->
            if(index>0) AdmDivider()
            AdmListRow(leaveKind(row.optString("kind")), row.optString("startDate")+" – "+row.optString("endDate")+" · "+leaveStatus(row.optString("status")), Icons.Default.CalendarMonth)
        }
    }
    val accepted=receipts.filter { it.optString("status") in setOf("approved","imported") && it.optBoolean("confirmed") && !it.isNull("amount") }
    AdmStat("Onaylı gönderilen fişler",money(accepted.sumOf { it.optDouble("amount",0.0) }),Icons.Default.ReceiptLong)
    if(receipts.isEmpty())Text("Seçili dönemde gönderilmiş fiş yok.",style=MaterialTheme.typography.bodySmall)
    else AdmCard(padding=0.dp) {
        receipts.forEachIndexed { index,row ->
            if(index>0) AdmDivider()
            AdmListRow(row.optString("category").ifBlank { "Fiş" },row.optString("date")+" · "+leaveStatus(row.optString("status"))+"\n"+row.optString("project"),Icons.Default.ReceiptLong,
                trailing={Text(if(row.isNull("amount")) "—" else money(row.optDouble("amount")),fontWeight=FontWeight.Bold)})
        }
    }
    Text("Fiş toplamı sadece bu çalışanın onaylanmış web fişlerinden oluşur; yerel giderlere yeniden eklenmez. Çalışanı bilinmeyen eski yerel masraflar dahil değildir.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}
