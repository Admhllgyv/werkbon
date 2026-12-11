package com.admtechnics.werkbon

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Strictly the same six-clock constraints as the Node server. */
internal fun reminderClockMinutes(value: String): Int {
    require(Regex("[0-9]{2}:[0-9]{2}").matches(value)) { "Saat HH:mm biçiminde olmalı." }
    val hour = value.take(2).toInt()
    val minute = value.takeLast(2).toInt()
    require(hour in 0..23 && minute in 0..59) { "Saat geçersiz." }
    return hour * 60 + minute
}
internal fun reminderClock(value: Int): String {
    require(value in 0..1439)
    return String.format(Locale.ROOT, "%02d:%02d", value / 60, value % 60)
}
internal fun validateReminderClocks(values: List<Int>) {
    require(values.size == 6 && values.all { it in 360..1259 } &&
        values.zipWithNext().all { (first, second) -> first < second }) {
        "Altı saat 06:00–20:59 arasında ve artan sırada olmalı."
    }
}
private data class ScheduleView(
    val scopeId: String, val name: String, val role: String, val active: Boolean, val revision: Int,
    val useDefault: Boolean, val effectiveFrom: String?, val clocks: List<Int>, val effective: List<Int>,
    val timing: ReminderTiming?, val preview: String?, val effectivePreview: String?
) {
    companion object {
        private fun clocks(json: JSONObject): List<Int> =
            listOf("start", "end").flatMap { phase ->
                val list = json.getJSONArray(phase)
                require(list.length() == 3)
                (0 until 3).map { reminderClockMinutes(list.getString(it)) }
            }.also(::validateReminderClocks)
        fun from(json: JSONObject): ScheduleView {
            val id = TeamApi.id(json.getString("scopeId"))
            val revision = json.getInt("revision")
            require(revision >= 0)
            return ScheduleView(id, if (id == "default") "Standart hatırlatma düzeni" else json.getString("name"),
                json.optString("role"), json.optBoolean("active", true), revision, json.getBoolean("useDefault"),
                json.optString("effectiveFrom").takeIf { !json.isNull("effectiveFrom") && it.isNotBlank() },
                clocks(json.getJSONObject("schedule")), clocks(json.getJSONObject("effectiveSchedule")),
                json.optJSONObject("timing")?.let(ReminderTiming::from),
                preview(json.optJSONObject("preview")),preview(json.optJSONObject("effectivePreview")))
        }
        private fun preview(json: JSONObject?): String? = json?.let {
            listOf("start", "end").joinToString("\n") { phase ->
                val events = it.getJSONArray(phase)
                (0 until events.length()).joinToString(" / ") { index ->
                    val event = events.getJSONObject(index)
                    val label = when (event.getString("kind")) {
                        "advance" -> "Ön bildirim"
                        "question" -> "Soru"
                        else -> "Tekrar"
                    }
                    "$label ${event.getString("time")}"
                }.ifEmpty { "Gönderim aralığı dışında" }
            }
        }
    }
}
private data class ReminderTiming(
    val advanceStart: Int? = null, val advanceEnd: Int? = null,
    val retry: Int = 120, val ownerAlert: Int? = null, val mutedMessages: Set<String> = emptySet()
) {
    companion object {
        fun from(json: JSONObject): ReminderTiming {
            fun value(key: String) = if (json.isNull(key)) null else json.getInt(key)
            val muted = json.optJSONArray("mutedMessages")
            return ReminderTiming(value("advanceStartMinutes"), value("advanceEndMinutes"),
                json.getInt("retryMinutes"), value("ownerAlertMinutes"),
                if (muted == null) emptySet() else (0 until muted.length()).map(muted::getString).toSet())
        }
    }

    fun json(): JSONObject {
        require(listOfNotNull(advanceStart, advanceEnd, retry, ownerAlert).all { it in 5..240 }) {
            "Aralıklar 5–240 dakika arasında olmalı."
        }
        return JSONObject().put("advanceStartMinutes", advanceStart ?: JSONObject.NULL)
            .put("advanceEndMinutes", advanceEnd ?: JSONObject.NULL).put("retryMinutes", retry)
            .put("ownerAlertMinutes", ownerAlert ?: JSONObject.NULL)
            .put("mutedMessages", JSONArray(mutedMessages.toList()))
    }
}
private data class ScheduleSettings(val today: String, val standard: ScheduleView, val workers: List<ScheduleView>) {
    companion object {
        fun from(json: JSONObject): ScheduleSettings {
            val users = json.getJSONArray("workers")
            return ScheduleSettings(json.getString("today"), ScheduleView.from(json.getJSONObject("standard")),
                (0 until users.length()).map { ScheduleView.from(users.getJSONObject(it)) })
        }
    }
}
private fun scheduleSummary(clocks: List<Int>): String =
    clocks.take(3).joinToString(" / ", transform = ::reminderClock) + "\n" +
        clocks.drop(3).joinToString(" / ", transform = ::reminderClock)

@Composable
internal fun TeamReminderSchedulePanel(onlyUserId:String?=null,currentWorkers:List<Worker>?=null,onConnect:(()->Unit)?=null) {
    val ctx = LocalContext.current
    val connection = remember { TeamCredentials.load(ctx) }
    val people = TeamStaffRoster.current(currentWorkers?:Store.load(ctx).workers)
    var accounts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var settings by remember { mutableStateOf<ScheduleSettings?>(null) }
    var selected by remember { mutableStateOf<ScheduleView?>(null) }
    var refresh by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(connection != null) }
    var error by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    LaunchedEffect(connection, refresh) {
        val session = connection ?: return@LaunchedEffect
        loading = true; error = ""
        try {
            val api=TeamApi(session)
            val rows=api.json("/api/admin/users").getJSONArray("users")
            accounts=(0 until rows.length()).map{rows.getJSONObject(it)}
            settings = ScheduleSettings.from(api.json("/api/admin/reminder-schedules"))
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { settings = null; error = e.message ?: "Hatırlatma ayarları alınamadı." }
        finally { loading = false }
    }
    AdmCard {
        AdmSection("Hatırlatma düzeni", Icons.Default.Schedule)
        Text("Açık olan sorular çalışma başlangıcında ve bitişinde gider. Ayarlar ertesi gün uygulanır.",
            style = MaterialTheme.typography.bodySmall)
        if (connection == null) {
            Text("Hatırlatma ayarları için portal bağlantısı gerekiyor.", color = MaterialTheme.colorScheme.error)
            if (onConnect != null) AdmAction("Portal bağlantısını aç", onConnect, icon = Icons.Default.Link, primary = false)
        }
        else AdmAction("Yenile", { refresh++ }, icon = Icons.Default.Refresh, primary = false, enabled = !loading)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary)
    }
    settings?.let { data ->
        val names=people.map{it.name}
        val confirmed=connection?.let{TeamWorkerLinks.confirmed(ctx,it.url,names)}.orEmpty()
        val selectedLinks=connection?.let{TeamWorkerLinks.selection(ctx,it.url,names)}.orEmpty()
        val linked=people.associateWith{TeamStaffRoster.currentAccount(it,accounts,confirmed[it.name].orEmpty(),selectedLinks[it.name].orEmpty())}
        if (connection != null && onlyUserId != null && linked.values.any{it?.optString("id")==onlyUserId} && data.workers.any { it.scopeId == onlyUserId && it.role == "employee" && it.active })
            TeamWhatsAppEventSettings(connection, onlyUserId)
        if(onlyUserId==null)AdmCard(padding = 0.dp) {
            AdmListRow(data.standard.name, data.standard.preview ?: scheduleSummary(data.standard.clocks), Icons.Default.Schedule,
                onClick = { if (!loading) selected = data.standard })
            if (data.standard.effective != data.standard.clocks || data.standard.preview != data.standard.effectivePreview)
                Text("Bugün: ${data.standard.effectivePreview ?: scheduleSummary(data.standard.effective)}", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
        AdmSection("Kişiye özel saatler", Icons.Default.Groups)
        AdmCard(padding = 0.dp) {
            val workers=people.filter{onlyUserId==null||linked[it]?.optString("id")==onlyUserId}
            if (workers.isEmpty()) AdmEmpty("Çalışan hesabı yok", "Önce çalışan kartından web hesabını doğrulayın.", Icons.Default.Groups)
            workers.forEachIndexed { index, person ->
                if (index > 0) AdmDivider()
                val id=linked[person]?.optString("id")
                val worker=data.workers.singleOrNull{it.scopeId==id&&it.role=="employee"&&it.active}
                AdmListRow(person.name, when{
                    worker==null->"Etkin çalışan web hesabı yok / doğrulanmadı"
                    worker.useDefault->"Standart düzen"
                    else->"Kişiye özel düzen"
                }, Icons.Default.PersonOutline,
                    onClick = { if (!loading&&worker!=null) selected = worker.copy(name=person.name) })
            }
        }
        Text("Bugün: ${data.today} · Belçika / Hollanda saat dilimi", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // The roster is local, even when remote schedule values are unavailable.
    if(settings==null&&onlyUserId==null){
        AdmSection("Kişiye özel saatler",Icons.Default.Groups)
        AdmCard(padding=0.dp){
            if(people.isEmpty())AdmEmpty("Çalışan yok","Çalışanlar bölümünden ekleyin.",Icons.Default.Groups)
            people.forEachIndexed{index,person->
                if(index>0)AdmDivider()
                AdmListRow(person.name,"Hatırlatma ayarları henüz doğrulanmadı",Icons.Default.PersonOutline)
            }
        }
    }
    val session = connection
    val current = selected
    val data = settings
    if (session != null && current != null && data != null) {
        ReminderScheduleEditor(session, current, data.standard, data.today, { selected = null },
            { saved ->
                settings = saved
                selected = null
                notice = "Hatırlatma düzeni kaydedildi. Yeni saatler ertesi gün uygulanır."
            })
    }
}

@Composable
private fun ReminderScheduleEditor(session: TeamConnection, item: ScheduleView, standard: ScheduleView,
                                   today: String, onDismiss: () -> Unit, onSaved: (ScheduleSettings) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val personal = item.scopeId != "default"
    var useDefault by remember(item) { mutableStateOf(personal && item.useDefault) }
    var values by remember(item) { mutableStateOf(item.clocks) }
    val initialTiming = item.timing ?: ReminderTiming()
    var byShift by remember(item) { mutableStateOf(item.timing != null) }
    var advanceStart by remember(item) { mutableStateOf(initialTiming.advanceStart?.toString()) }
    var advanceEnd by remember(item) { mutableStateOf(initialTiming.advanceEnd?.toString()) }
    var retry by remember(item) { mutableStateOf(initialTiming.retry.toString()) }
    var ownerAlert by remember(item) { mutableStateOf(initialTiming.ownerAlert?.toString()) }
    var mutedMessages by remember(item) { mutableStateOf(initialTiming.mutedMessages) }
    var error by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val stageNames = listOf("İlk mesaj", "Tekrar", "Yönetici uyarısı")
    AdmSheet("Hatırlatma saatleri", { if (!saving) onDismiss() }, item.name) {
        if (personal) AdmCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Standart düzeni kullan", style = MaterialTheme.typography.titleSmall)
                    Text("Firma saatlerini otomatik takip eder.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = useDefault, onCheckedChange = { useDefault = it; error = "" }, enabled = !saving)
            }
        }
        if (useDefault) {
            Text(item.preview ?: scheduleSummary(standard.clocks),style=MaterialTheme.typography.bodyMedium)
        } else {
            if (item.timing == null) Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
                Text("Çalışma saatine göre hesapla", Modifier.weight(1f), style=MaterialTheme.typography.titleSmall)
                Switch(checked=byShift,onCheckedChange={byShift=it;error=""},enabled=!saving)
            }
            if (byShift) {
                ReminderOffsetField("Başlangıçtan önce", advanceStart, "30", !saving) {advanceStart=it;error=""}
                ReminderMessageSwitch("Başlangıç sorusu", "start_question", mutedMessages, !saving) { mutedMessages = it }
                ReminderMessageSwitch("Eksik başlangıç hatırlatması", "start_retry", mutedMessages, !saving) { mutedMessages = it }
                ReminderOffsetField("Bitişten önce", advanceEnd, "30", !saving) {advanceEnd=it;error=""}
                ReminderMessageSwitch("Bitiş ve mola sorusu", "end_question", mutedMessages, !saving) { mutedMessages = it }
                ReminderMessageSwitch("Eksik bitiş hatırlatması", "end_retry", mutedMessages, !saving) { mutedMessages = it }
                OutlinedTextField(retry,{retry=it;error=""},Modifier.fillMaxWidth(),
                    enabled=!saving&&!("start_retry" in mutedMessages && "end_retry" in mutedMessages),
                    label={Text("Yanıt yoksa tekrar (dakika)")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                ReminderOffsetField("Tekrardan sonra yönetici uyarısı",ownerAlert,"30",!saving) {ownerAlert=it;error=""}
                Text("Yönetici uyarısı Ekip ekranında görünür.",style=MaterialTheme.typography.bodySmall)
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("Sabah", "Akşam").forEachIndexed { phase, title ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    stageNames.forEachIndexed { stage, label ->
                        val index = phase * 3 + stage
                        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        AdmAction(reminderClock(values[index]), {
                            pickTime(ctx, values[index]) { picked ->
                                values = values.toMutableList().apply { set(index, picked) }
                                error = ""
                            }
                        }, icon = Icons.Default.Schedule, primary = false, enabled = !useDefault && !saving)
                    }
                }
            }
            }
        }
        AdmCard {
            Text("Bugün geçerli · $today", style = MaterialTheme.typography.titleSmall)
            Text(item.effectivePreview ?: scheduleSummary(item.effective), style = MaterialTheme.typography.bodyMedium)
            if (item.effectiveFrom != null && item.effectiveFrom > today)
                Text("Önceki değişiklik ${item.effectiveFrom} tarihinde uygulanır.", style = MaterialTheme.typography.bodySmall)
            Text("Yeni düzen ertesi günden itibaren kullanılır.", style = MaterialTheme.typography.bodySmall)
        }
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Vazgeç", onDismiss, Modifier.weight(1f), primary = false, enabled = !saving)
            AdmAction("Kaydet", {
                scope.launch {
                    saving = true; error = ""
                    try {
                        val payload = JSONObject().put("revision", item.revision).put("useDefault", useDefault)
                        if (!useDefault && byShift) {
                            fun minutes(text:String):Int = requireNotNull(text.toIntOrNull()) { "Dakika değerini girin." }
                            payload.put("timing", ReminderTiming(advanceStart?.let(::minutes), advanceEnd?.let(::minutes),
                                minutes(retry),ownerAlert?.let(::minutes),mutedMessages).json())
                        } else if (!useDefault) {
                            validateReminderClocks(values)
                            payload.put("start", JSONArray(values.take(3).map(::reminderClock)))
                                .put("end", JSONArray(values.drop(3).map(::reminderClock)))
                        }
                        val response = TeamApi(session).json("/api/admin/reminder-schedules/${TeamApi.id(item.scopeId)}", "PUT", payload)
                        onSaved(ScheduleSettings.from(response))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Ayarlar kaydedilemedi." }
                    finally { saving = false }
                }
            }, Modifier.weight(1f), Icons.Default.Check, enabled = !saving)
        }
    }
}

@Composable
private fun ReminderMessageSwitch(
    label: String, key: String, muted: Set<String>, enabled: Boolean, change: (Set<String>) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(checked = key !in muted, onCheckedChange = { change(if (it) muted - key else muted + key) }, enabled = enabled)
    }
}

@Composable
private fun ReminderOffsetField(label:String,value:String?,initial:String,enabled:Boolean,onChange:(String?)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
        Switch(checked=value!=null,onCheckedChange={onChange(if(it)initial else null)},enabled=enabled)
    }
    if(value!=null)OutlinedTextField(value,{onChange(it)},Modifier.fillMaxWidth(),enabled=enabled,
        label={Text("$label (dakika)")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
}
