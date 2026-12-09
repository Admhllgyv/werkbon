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
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale

private fun invoiceDate(invoice: SentInvoice): LocalDate? {
    val value = invoice.date.substringBefore(' ')
    return runCatching { LocalDate.parse(value, DateTimeFormatter.ofPattern("dd/MM/yyyy")) }.getOrNull()
        ?: runCatching { LocalDate.parse(value.take(10)) }.getOrNull()
}

@Composable
fun OzetScreen(state: AppState, title: String) {
    val ctx = LocalContext.current
    var monthly by rememberSaveable { mutableStateOf(false) }
    var month by rememberSaveable(stateSaver = ReportMonthSaver) { mutableStateOf(YearMonth.from(mondayOf(WeekNav.year, WeekNav.week))) }
    var year by rememberSaveable { mutableStateOf(WeekNav.year) }
    var week by rememberSaveable { mutableStateOf(WeekNav.week) }
    var detailsProject by rememberSaveable { mutableStateOf<String?>(null) }
    var workerFilter by rememberSaveable { mutableStateOf("") }
    var selectedMonthWeek by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val workRevision by WeekStore.changes.collectAsState()
    val allWork = remember(workRevision) { reportWork(WeekStore.load(ctx)) }
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val allExpenses = remember(expenseRevision) { reportExpenses(ExpenseStore.load(ctx)) }
    val monday = mondayOf(year, week)
    val periodWork = if (monthly) allWork.filter { YearMonth.from(it.date) == month } else allWork.filter { it.year == year && it.week == week }
    val workers=currentWorkerNames(state)
    val selectedWorker=workerFilter.takeIf{it in workers}.orEmpty()
    val work=if(selectedWorker.isBlank())periodWork else periodWork.filter{it.entry.worker==selectedWorker}
    val first=if(monthly)month.atDay(1) else monday
    val last=if(monthly)month.atEndOfMonth() else monday.plusDays(6)
    val finance=periodFinance(state,periodWork,first,last)
    var payDetail by remember { mutableStateOf<String?>(null) }
    val expenses = if (monthly) allExpenses.filter { YearMonth.from(it.date) == month } else allExpenses.filter { it.date >= monday && it.date < monday.plusWeeks(1) }
    val invoiceCount = state.visibleInvoices.count { invoice -> invoiceDate(invoice)?.let { date -> if (monthly) YearMonth.from(date) == month else date >= monday && date < monday.plusWeeks(1) } ?: false }
    val missing = reportMissing(state, work)
    val chartMondays = generateSequence(month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value - 1).toLong())) { it.plusWeeks(1) }
        .takeWhile { it <= month.atEndOfMonth() }.filter { it.plusDays(6) >= month.atDay(1) }.toList()
    val dailyLabels = listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz").take(if (work.any { it.entry.day == 6 }) 7 else 6)
    val chartLabels = if (monthly) chartMondays.map { "H${it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)}" } else dailyLabels
    val chartValues = if (monthly) chartMondays.map { start -> work.filter { it.date >= start && it.date < start.plusWeeks(1) }.sumOf { it.entry.hours() } }
        else dailyLabels.indices.map { day -> work.filter { it.entry.day == day }.sumOf { it.entry.hours() } }
    val dateFormat = DateTimeFormatter.ofPattern("dd MMM", Locale("tr", "TR"))

    AdmScreen {
        if (monthly) ReportMonthPicker(month) { month = it }
        else AdmWeekPicker(year, week) { y, w -> year = y; week = w; WeekNav.year = y; WeekNav.week = w }
        AdmPeriodModeSwitch(monthly, { monthly = false }, {
            if (!monthly) month = YearMonth.from(mondayOf(year, week))
            monthly = true
        })
        AdmSummaryBand(expandToContent=true){
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
                Text("ADM Technics'e kalan",color=MaterialTheme.colorScheme.inverseOnSurface,style=MaterialTheme.typography.bodySmall)
                Text(if(finance.complete)money(finance.left) else "—",color=MaterialTheme.colorScheme.inversePrimary,style=MaterialTheme.typography.headlineSmall)
                Text("İşçilik ve tanımlı net maaş ödemeleri sonrası",color=MaterialTheme.colorScheme.inverseOnSurface,style=MaterialTheme.typography.bodySmall)
                HorizontalDivider(color=MaterialTheme.colorScheme.inverseOnSurface.copy(alpha=.18f))
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    AdmHeroMetric("İşçilik cirosu",money(finance.revenue),Modifier.weight(1f))
                    AdmHeroMetric("Toplam çalışma",hoursText(finance.hours)+" sa",Modifier.weight(1f))
                }
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    AdmHeroMetric("Saatlik çalışan ödemesi",money(finance.hourly),Modifier.weight(1f))
                    AdmHeroMetric(if(monthly)"Sabit maaşlar" else "Sabit maaş karşılığı",money(finance.fixed),Modifier.weight(1f))
                }
            }
        }
        AdmCard{
            AdmSection("Maaş hedefi",Icons.Default.Payments)
            val fraction=if(finance.fixed>0&&finance.complete)(finance.contribution/finance.fixed).coerceIn(0.0,1.0).toFloat() else 0f
            FinanceAmountRow("ADM katkısı / hedef",finance.contribution)
            if(finance.fixed>0&&finance.complete){
                LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth())
                Text(money(finance.contribution)+" / "+money(finance.fixed)+" · "+if(finance.contribution>=finance.fixed)"Maaş bütçesi karşılandı" else money((finance.fixed-finance.contribution).coerceAtLeast(0.0))+" daha gerekli",style=MaterialTheme.typography.bodySmall)
            }else Text(if(finance.fixed==0.0)"Sabit maaş hedefi tanımlı değil." else "Eksik ücret veya proje nedeniyle hedef doğrulanamadı.",style=MaterialTheme.typography.bodySmall)
            finance.lines.filter{it.fixed>0}.forEach{FinanceAmountRow(it.name,it.fixed)}
        }
        Text("Net maaş bütçesi üzerinden çalışma performansı. BTW, fişler, diğer giderler ve vergiler bu kazanç hesabına dahil değildir. Muhasebesel net kâr değildir.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        if(!finance.complete)FinanceNotice("Eksik müşteri veya çalışan ücreti var. Kalan tutar doğrulanamadı.",true)
        AdmSection("Çalışanlar ve firma kazancı",Icons.Default.Groups)
        Picker("Çalışan",selectedWorker.ifBlank{"Tümü"},listOf("Tümü")+workers.filter{it!="Tümü"},{workerFilter=if(it=="Tümü")"" else it})
        AdmCard(padding=0.dp){
            val owner=finance.lines.filter{it.role==WorkerPayKind.OWNER}.singleOrNull()
            val lines=finance.lines.filter{it.name in workers&&(selectedWorker.isBlank()||it.name==selectedWorker)}.sortedBy{if(it.name==owner?.name)0 else 1}
            if(lines.isEmpty())AdmEmpty("Kayıt yok","Seçilen dönemde çalışma veya net ödeme yok.",Icons.Default.Groups)
            lines.forEachIndexed{index,line->
                val isOwner=line.name==owner?.name
                val fixed=if(isOwner)finance.fixed else if(owner==null)line.fixed else 0.0
                val role=line.role?.label.orEmpty()
                AdmListRow(line.name,hoursText(line.hours)+" sa · "+role+"\n"+if(isOwner)"Net ödemeler: "+money(fixed)
                    else if(line.role==WorkerPayKind.OFFICE)"Net ödeme karşılığı: "+money(line.fixed) else "Çalışan alacağı: "+(line.hourly?.let(::money)?:"—"),
                    Icons.Default.PersonOutline,trailing={
                        Column(horizontalAlignment=Alignment.End){
                            Text(if(line.role==WorkerPayKind.OFFICE)money(line.fixed) else if(line.revenue!=null&&line.hourly!=null)money(line.revenue-line.hourly-fixed) else "—",fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
                            Text(if(isOwner)"ADM'ye kalan" else if(line.role==WorkerPayKind.OFFICE)"Net ödeme" else "ADM katkısı",style=MaterialTheme.typography.labelSmall)
                        }
                    },onClick={payDetail=line.name})
                if(index<lines.lastIndex)AdmDivider()
            }
        }
        AdmSection("Proje bazında çalışma",Icons.Default.FolderOpen)
        Text("Proje katkısı · sabit maaş öncesi", style=MaterialTheme.typography.bodySmall)
        AdmCard(padding=0.dp){
            if(work.isEmpty())AdmEmpty("Proje yok","Seçilen dönemde çalışma yok.",Icons.Default.FolderOpen)
            work.groupBy{it.entry.project}.entries.forEachIndexed{index,(label,rows)->
                val contributionRows=contributionWork(state,rows)
                val cost=datedWorkforceCosts(state,contributionRows)
                val revenue=contributionRevenue(state,contributionRows)
                if(index>0)AdmDivider()
                AdmListRow(label,hoursText(rows.sumOf{it.entry.hours()})+" sa · "+money(revenue)+" ciro",Icons.Default.FolderOpen,
                    trailing={Text(if(cost.missingWorkers.isEmpty()&&reportMissing(state,contributionRows).isEmpty())money(revenue-cost.total) else "—",color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)},onClick={detailsProject=label})
            }
        }
        AdmCard {
            AdmSection(if (monthly) "Haftalık çalışma · "+reportMonths[month.monthValue - 1] else "Günlük çalışma", Icons.Default.BarChart)
            AdmBarChart(chartLabels, chartValues)
        }
        if (monthly) {
            AdmSection("Aylık hafta dökümü", Icons.Default.CalendarMonth)
            AdmCard(padding = 0.dp) {
                chartMondays.forEachIndexed { index, start ->
                    val period = start.get(IsoFields.WEEK_BASED_YEAR) to start.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
                    val rows = work.filter { it.year == period.first && it.week == period.second }
                    if (index > 0) AdmDivider()
                    AdmListRow("Hafta ${period.second}",
                        "${maxOf(start, month.atDay(1)).format(dateFormat)} – ${minOf(start.plusDays(6), month.atEndOfMonth()).format(dateFormat)}",
                        Icons.Default.CalendarToday, trailing = {
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${hoursText(rows.sumOf { it.entry.hours() })} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                Text(money(reportAmount(state, rows)), style = MaterialTheme.typography.labelMedium)
                            }
                        }, onClick = { selectedMonthWeek = period })
                }
            }
        }
        if (work.isEmpty() && expenses.isEmpty()) AdmEmpty("Bu dönemde kayıt yok", "Önceki veya sonraki döneme geçebilir ya da Werkbon’dan çalışma ekleyebilirsiniz.", Icons.Default.EventNote)
        else {
            if(work.isNotEmpty()||finance.fixed>0){
                WorkerEarningsSummary(state,work,finance,last,selectedWorker,if(monthly)"Çalışanların aylık ücretleri" else "Çalışanların haftalık ücretleri")
            }
            AdmSection("Fiş ve giderler", Icons.Default.ReceiptLong)
            AdmStat("Toplam gider", money(expenses.sumOf { it.expense.amount }), Icons.Default.ReceiptLong)
            if (expenses.isEmpty()) Text("Bu döneme ait gider kaydı yok.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else AdmCard(padding = 0.dp) {
                expenses.sortedBy { it.date }.forEachIndexed { index, row ->
                    AdmListRow(row.expense.category, "${row.date.format(dateFormat)} · ${row.expense.project}", Icons.Default.ReceiptLong,
                        trailing = {
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(money(row.expense.amount), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                if (row.expense.image.isNotBlank()) Thumb(File(receiptsDir(ctx), row.expense.image))
                            }
                        })
                    if (index < expenses.lastIndex) AdmDivider()
                }
            }
        }
        Text("İş tutarı çalışma saatleri üzerinden hesaplanır; KDV ve giderler dahil değildir. Fatura sayısı, bu uygulamada kayıtlı faturaların düzenlenme tarihine göredir.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    payDetail?.let{name->
        val line=finance.lines.singleOrNull{it.name==name}
        if(line!=null)AdmSheet(name,{payDetail=null},"Çalışan ve firma kazancı"){
            FinanceAmountRow("İşçilik cirosu",line.revenue?:0.0)
            line.hourly?.let{FinanceAmountRow("Saatlik ödeme",it)}
            if(line.role==WorkerPayKind.OWNER){
                finance.lines.filter{it.fixed>0}.forEach{FinanceAmountRow(it.name+" · net ödeme",it.fixed)}
                if(line.revenue!=null&&line.hourly!=null)FinanceAmountRow("ADM'ye kalan",line.revenue-line.hourly-finance.fixed,strong=true)
            }else if(line.fixed>0)FinanceAmountRow("Net ödeme karşılığı",line.fixed)
            GroupedWorkDays(periodWork.filter{it.entry.worker==name})
        }
    }
    selectedMonthWeek?.let { period ->
        AdmSheet("${period.first} · Hafta ${period.second}", { selectedMonthWeek = null }, "${reportMonths[month.monthValue - 1]} ${month.year} · seçili ayın kayıtları") {
            val rows = work.filter { it.year == period.first && it.week == period.second }
            if (rows.isEmpty()) AdmEmpty("Çalışma kaydı yok", "Bu hafta ve filtre için saat kaydedilmemiş.", Icons.Default.EventNote)
            else GroupedWorkDays(rows)
        }
    }
    detailsProject?.let{label->AdmSheet("Çalışma kayıtları",{detailsProject=null},label){
        val groupedWeeks=work.filter{it.entry.project==label}.groupBy{it.year to it.week}.entries.sortedBy{mondayOf(it.key.first,it.key.second)}
        groupedWeeks.forEach { (period, weekRows) ->
            if (monthly) {
                AdmSection("${period.first} · Hafta ${period.second}", Icons.Default.DateRange)
                Text("Hafta toplamı · ${hoursText(weekRows.sumOf { it.entry.hours() })} saat", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            GroupedWorkDays(weekRows)
        }
    }}
}

internal data class WorkerCostLine(val name: String, val hours: Double, val rate: Double?, val amount: Double?)
internal data class WorkforceCosts(val total: Double, val lines: List<WorkerCostLine>, val missingWorkers: List<String>)

internal fun workforceCosts(state: AppState, entries: List<WorkEntry>): WorkforceCosts {
    val lines = entries.groupBy { it.worker }.map { (name, rows) ->
        val hours = r2(rows.sumOf { it.hours() })
        val rate = state.workers.singleOrNull { it.name.trim().equals(name.trim(), true) }?.rate?.takeIf { it.isFinite() && it >= 0.0 }
        WorkerCostLine(name, hours, rate, rate?.let { r2(hours * it) })
    }
    return WorkforceCosts(r2(lines.sumOf { it.amount ?: 0.0 }), lines, lines.filter { it.rate == null }.map { it.name })
}

@Composable
private fun WorkerEarningsSummary(state:AppState,entries:List<ReportWork>,finance:AdmPeriodFinance,last:LocalDate,selectedWorker:String,heading:String){
    val costs=datedWorkforceCosts(state,entries)
    val rows=currentWorkerNames(state).filter{selectedWorker.isBlank()||it==selectedWorker}.map{name->
        name to workerPayDisplay(state,name,costs,finance,last)
    }.filter{it.second.role!=WorkerPayKind.OFFICE}
    AdmSection(heading,Icons.Default.Groups)
    AdmCard(padding=0.dp){
        rows.forEachIndexed{index,(name,pay)->
            val hours=entries.filter{it.entry.worker==name}.sumOf{it.entry.netMinutes()}/60.0
            AdmListRow(name,"${hoursText(hours)} sa · ${pay.description}",Icons.Default.PersonOutline,
                trailing={Text(pay.amount?.let(::money)?:"—",fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)})
            if(index<rows.lastIndex)AdmDivider()
        }
    }
    val missing=rows.filter{it.second.amount==null}.map{it.first}
    AdmStat(if(missing.isEmpty())"Toplam çalışan ücreti" else "Bilinen çalışan ücretleri",money(rows.sumOf{it.second.amount?:0.0}),Icons.Default.Payments)
    Text("Aktif çalışanlar · saatlik ödeme ve dönemin sabit maaş karşılığı. Maaş firma kazancından ikinci kez düşülmez. Eski kayıtlar firma toplamında ve proje geçmişinde korunur.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    if(missing.isNotEmpty())Text("Ücreti bulunmayan çalışanlar: ${missing.joinToString()}. Toplama dahil edilmediler.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
}

@Composable
internal fun GroupedWorkDays(rows: List<ReportWork>, projectHistory: Boolean = false, onOpen: ((ReportWork) -> Unit)? = null) {
    val dateFormat = DateTimeFormatter.ofPattern("dd MMMM yyyy · EEEE", Locale("tr", "TR"))
    val days = rows.groupBy { it.date }.toSortedMap().entries.toList()
    val ordered = if (projectHistory) days.asReversed() else days
    ordered.forEach { (date, dayRows) ->
        AdmCard(padding = 0.dp) {
            AdmListRow(date.format(dateFormat), "Gün toplamı", Icons.Default.CalendarToday,
                trailing = { Text("${hoursText(dayRows.sumOf { it.entry.hours() })} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) })
            AdmDivider()
            dayRows.sortedWith(compareBy<ReportWork> { it.entry.project }.thenBy { it.entry.worker }).forEachIndexed { index, row ->
                val hours = "${hm(row.entry.start)} – ${hm(row.entry.end)} · Mola ${hm(row.entry.pause)}"
                AdmListRow(row.entry.worker, if (projectHistory) hours else "${row.entry.project}\n$hours", Icons.Default.PersonOutline,
                    trailing = { Text("${hoursText(row.entry.hours())} sa", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
                    onClick = onOpen?.let { open -> { open(row) } })
                if (index < dayRows.lastIndex) AdmDivider()
            }
        }
    }
}
