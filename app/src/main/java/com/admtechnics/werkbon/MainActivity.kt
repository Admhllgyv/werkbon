package com.admtechnics.werkbon

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.admtechnics.werkbon.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private var startupComplete = false
    private var foreground by mutableStateOf(false)
    private var managerLink by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveManagerLink(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pendingManagerLink", managerLink)
    }

    private fun receiveManagerLink(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val link = intent.dataString ?: return
            if (ManagerAppLink.parse(link) != null) managerLink = link
        }
    }

    override fun onStart() {
        super.onStart()
        foreground=true
        if (startupComplete) BackupManager.onAppOpened(applicationContext)
    }

    override fun onStop() {
        foreground=false
        if (startupComplete) BackupManager.onAppBackgrounded(applicationContext)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) receiveManagerLink(intent)
        else managerLink = savedInstanceState.getString("pendingManagerLink") ?: savedInstanceState.getString("pendingLeaveLink")
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = BrandNavy.toArgb()
        window.navigationBarColor = BrandNavy.toArgb()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            val ctx = applicationContext
            var state by remember { mutableStateOf<AppState?>(null) }
            var startupError by remember { mutableStateOf<String?>(null) }
            var saveError by remember { mutableStateOf<String?>(null) }
            var pendingSave by remember { mutableStateOf<AppState?>(null) }
            var reload by remember { mutableStateOf(0) }
            LaunchedEffect(reload) {
                startupComplete = false
                state = null
                startupError = null
                try {
                    state = withContext(Dispatchers.IO) {
                        // Snapshot existing files before new fields are serialized or any defaults are written.
                        BackupManager.initialize(ctx)
                        DataFiles.withLock {
                            val exists = DataFiles.readText(ctx, "werkbon_data.json") != null
                            if (!exists) {
                                check(listOf("werkbon_weeks.json", "werkbon_expenses.json", DocumentStore.FILE_NAME)
                                    .none { File(ctx.filesDir, it).exists() }) {
                                    "Firma kayıt dosyası eksik; mevcut çalışma kayıtları korunuyor. Tam yedekten geri yükleyin."
                                }
                            }
                            val loaded = Store.load(ctx)
                            WeekStore.load(ctx)
                            ExpenseStore.load(ctx)
                            DocumentStore.load(ctx)
                            if (!exists) Store.save(ctx, loaded)
                            TeamCorrectionSync.adoptLegacyForAuthority(ctx)
                            loaded
                        }.also { BackupManager.onAppOpened(ctx) }
                    }
                    startupComplete = true
                    // The APK remains the source of truth. A failed network sync never
                    // blocks local startup or overwrites local company data.
                    kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                        runCatching { state?.let { TeamCatalogSync.synchronize(ctx, it) } }
                            .onFailure { android.util.Log.w("ADM-TeamSync", "Automatic startup synchronization deferred") }
                    }
                } catch (e: Exception) {
                    startupError = e.message ?: "Kayıtlar güvenli biçimde açılamadı."
                }
            }
            val current = state
            val financeWorkRevision by WeekStore.changes.collectAsState()
            val financeExpenseRevision by ExpenseStore.changes.collectAsState()
            val financeMail by BestellingInbox.snapshot.collectAsState()
            val financeJournalRevision by BillitInvoiceJournal.changes.collectAsState()
            val lastFinanceSources=remember(reload){mutableStateOf<WeeklyInvoiceDrafts.SourceData?>(null)}
            LaunchedEffect(current,foreground,reload,financeWorkRevision,financeExpenseRevision,financeMail,financeJournalRevision,saveError){
                if(current==null||!foreground||saveError!=null)return@LaunchedEffect
                try {
                    val workRevision=financeWorkRevision
                    val expenseRevision=financeExpenseRevision
                    val journalRevision=financeJournalRevision
                    val mail=financeMail
                    val period=WeekNav.year to WeekNav.week
                    val previous=lastFinanceSources.value
                    val (next,sources)=withContext(Dispatchers.IO){
                        val data=WeeklyInvoiceDrafts.readSourceData(ctx)
                        WeeklyInvoiceDrafts.prepareForeground(ctx,current,mail,selectedPeriod=period,data=data,previous=previous) to data
                    }
                    DataFiles.withLock{
                        TeamCorrectionSync.requireLocalDraftStable(ctx)
                        BillitInvoiceJournal.requireClear(ctx)
                        if(state==current&&WeekStore.changes.value==workRevision&&
                            ExpenseStore.changes.value==expenseRevision&&BillitInvoiceJournal.changes.value==journalRevision&&
                            BestellingInbox.snapshot.value==mail&&Store.load(ctx)==current){
                            if(next!=current){Store.save(ctx,next);state=next}
                            lastFinanceSources.value=sources
                        }
                    }
                }catch(e:kotlinx.coroutines.CancellationException){throw e}
                catch(_:Exception){android.util.Log.w("ADM-Finance","Automatic draft preparation deferred")}
            }
            LaunchedEffect(current!=null,foreground,reload) {
                if(current==null||!foreground)return@LaunchedEffect
                while(true){
                    TeamForegroundSync.refresh(ctx)
                    kotlinx.coroutines.delay(TeamForegroundSync.INTERVAL_MS)
                }
            }
            val bestellingCustomers=current?.let(BestellingMailMatching::tracked)
            LaunchedEffect(bestellingCustomers,foreground,reload) {
                if(current==null||!foreground){BestellingInbox.clear();return@LaunchedEffect}
                while(true){
                    BestellingInbox.refresh(ctx)
                    kotlinx.coroutines.delay(BestellingInbox.INTERVAL_MS)
                }
            }
            LaunchedEffect(current!=null,foreground,reload,saveError){
                if(current==null||!foreground||saveError!=null){InvoiceReadyNotices.clear();return@LaunchedEffect}
                while(true){
                    InvoiceReadyNotices.sync(ctx,BestellingInbox.snapshot.value)
                    kotlinx.coroutines.delay(InvoiceReadyNotices.INTERVAL_MS)
                }
            }
            WerkbonTheme(current ?: Store.defaults()) {
                val chrome = MaterialTheme.colorScheme.inverseSurface
                SideEffect {
                    window.statusBarColor = chrome.toArgb()
                    window.navigationBarColor = chrome.toArgb()
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = chrome.luminance() > .5f
                        isAppearanceLightNavigationBars = chrome.luminance() > .5f
                    }
                }
                when {
                    startupError != null -> Scaffold(topBar = { AdmAppHeader("Kayıt kurtarma") }) { padding ->
                        AdmScreen(Modifier.padding(padding)) {
                            AdmCard {
                                AdmSection("Kayıtlarınızı kontrol edelim", Icons.Default.Restore)
                                Text(startupError.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                                Text("Mevcut dosyalar yeni kayıtlarla değiştirilmedi. Bir yedek seçerek geri yükleyebilir veya açılışı yeniden deneyebilirsiniz.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                AdmAction("Yeniden dene", { reload++ }, icon = Icons.Default.Refresh, primary = false)
                            }
                            BackupScreen { reload++ }
                        }
                    }
                    current != null -> key(reload) {
                        WerkbonApp(current, onRestored = { reload++ }) { updated ->
                            try {
                                Store.save(ctx, updated)
                                state = updated
                                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                                    runCatching { TeamCatalogSync.synchronize(ctx, updated) }
                                        .onFailure { android.util.Log.w("ADM-TeamSync", "Automatic change synchronization deferred") }
                                }
                            } catch (e: Exception) {
                                pendingSave = updated
                                saveError = e.message ?: "Değişiklikler kaydedilemedi."
                            }
                        }
                        managerLink?.let { value ->
                            key(value) {
                                ManagerAppLink.parse(value)?.let { link ->
                                    when (link.kind) {
                                        ManagerAppLink.Kind.LEAVE -> LinkedLeaveSheet(link) { managerLink = null }
                                        ManagerAppLink.Kind.CORRECTION -> LinkedCorrectionSheet(current, link) { managerLink = null }
                                        ManagerAppLink.Kind.SIGNATURE -> LinkedSignatureSheet(link) { managerLink = null }
                                        ManagerAppLink.Kind.WORK -> LinkedPendingWorkSheet(current, link) { managerLink = null }
                                        ManagerAppLink.Kind.MISSING -> LinkedMissingWorkSheet(link) { managerLink = null }
                                        ManagerAppLink.Kind.SUMMARY -> LinkedManagerSummarySheet(link) { managerLink = null }
                                    }
                                }
                            }
                        }
                    }
                    else -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Image(painterResource(R.drawable.adm_logo), "ADM Technics", Modifier.size(150.dp, 90.dp))
                            Spacer(Modifier.height(20.dp))
                            CircularProgressIndicator(Modifier.size(28.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("Kayıtlar ve yedekler kontrol ediliyor…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                val pendingInvoice = pendingSave?.sentInvoices?.any { candidate ->
                    state?.sentInvoices.orEmpty().none { it.invoiceNumber == candidate.invoiceNumber }
                } == true
                if (saveError != null) AlertDialog(onDismissRequest = {}, title = { Text("Değişiklik kaydedilemedi") },
                    text = { Text("${saveError.orEmpty()}\n\nDeğişikliğiniz bellekte bekliyor. Cihazın depolama alanını kontrol edip yeniden deneyin.") },
                    confirmButton = { TextButton(onClick = {
                        try {
                            pendingSave?.let { updated ->
                                Store.save(ctx,updated);state=updated
                                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch{
                                    runCatching{TeamCatalogSync.synchronize(ctx,updated)}.onFailure{android.util.Log.w("ADM-TeamSync","Retry synchronization deferred")}
                                }
                            }
                            pendingSave = null; saveError = null
                        } catch (e: Exception) { saveError = e.message ?: "Kaydetme başarısız." }
                    }) { Text("Yeniden kaydet") } },
                    dismissButton = { if (!pendingInvoice) TextButton(onClick = { pendingSave = null; saveError = null }) { Text("Bu değişiklikten vazgeç") } })
            }
        }
    }
}

private data class AppTab(val id: Int, val title: String, val heading: String, val icon: ImageVector)
private val appTabs = listOf(
    AppTab(7, "Ana sayfa", "Ana sayfa", Icons.Default.Home),
    AppTab(0, "Werkbon", "Werkbon", Icons.Default.Assignment),
    AppTab(1, "Özet", "Özet", Icons.Default.BarChart),
    AppTab(2, "Ekip", "Ekip", Icons.Default.Groups),
    AppTab(3, "Projeler", "Projeler", Icons.Default.Folder),
    AppTab(4, "Proforma", "Proforma", Icons.Default.Description),
    AppTab(5, "Faturalar", "Faturalar", Icons.Default.ReceiptLong),
    AppTab(6, "Ayarlar", "Ayarlar", Icons.Default.Settings)
)

@Composable
fun WerkbonApp(state: AppState, initialTab: Int = 7, onRestored: () -> Unit = {}, onChange: (AppState) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var target by rememberSaveable { mutableStateOf("") }
    var manualProforma by rememberSaveable { mutableStateOf<String?>(null) }
    var requestOrderPdf by rememberSaveable { mutableStateOf(false) }
    var day by rememberSaveable { mutableStateOf(0) }
    var historicalWork by remember { mutableStateOf<ReportWork?>(null) }
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    BackHandler(enabled = tab != 7) { focus.clearFocus(); target=""; tab = 7 }
    val dashboardOrders=rememberDashboardOrders(state)
    val heading = appTabs.firstOrNull { it.id == tab }?.heading ?: "İş Yönetimi"
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AdmAppHeader(heading) },
        bottomBar = { AdmNavigation(tab) { focus.clearFocus(); target=""; tab = it } }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            key(tab) {
                when (tab) {
                    0 -> WerkbonScreen(state, "Werkbon", initialAction=target,initialDay=day,
                        historicalWork=historicalWork,onHistoricalWorkOpened={historicalWork=null},
                        onManualProforma={label,y,w->WeekNav.year=y;WeekNav.week=w;manualProforma=label;tab=4})
                    1 -> OzetScreen(state, "Özet")
                    2 -> TeamHubScreen(state, onChange,initialSection=when(target){"timewax"->5;"pending"->0;"leave"->3;"missing"->2;"signatures"->6;"corrections"->7;else->-1},onQuickWork={date->WeekNav.year=date.get(java.time.temporal.IsoFields.WEEK_BASED_YEAR);WeekNav.week=date.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR);target="work";day=date.dayOfWeek.value-1;tab=0})
                    3 -> ProjectsScreen(state,onEditWork={row->
                        WeekNav.year=row.year;WeekNav.week=row.week
                        historicalWork=row;target="";tab=0
                    },onChange=onChange)
                    4 -> ProformaScreen(state, onChange, "Proforma", onOrderPdf = { requestOrderPdf = true; tab = 5 },
                        onProjects={focus.clearFocus();target="";tab=3},manualProject=manualProforma,
                        onManualHandled={manualProforma=null})
                    5 -> InvoicesScreen(state, onChange, "Faturalar", requestOrderPdf) { requestOrderPdf = false }
                    6 -> SettingsScreen(state, onChange, "Ayarlar", onRestored, portalConnection = target == "portal-settings")
                    else -> DashboardScreen(state,{focus.clearFocus();target="";tab=it},{action,selectedDay->
                        focus.clearFocus();target=action;day=selectedDay
                        tab=when(action){"timewax","pending","leave","missing","signatures","corrections"->2;"portal-settings"->6;else->0}
                    },onChange=onChange,orders=dashboardOrders)
                }
            }
        }
    }
}

@Composable
fun AdmAppHeader(title: String) {
    val chrome = MaterialTheme.colorScheme.inverseSurface
    val background = if (chrome == BrandNavy) {
        Brush.horizontalGradient(listOf(Color(0xFF142C40),Color(0xFF0C202F)))
    } else admChromeBrush()
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("adm-app-header").background(background).statusBarsPadding()) {
        val compact = maxWidth < 350.dp
        Row(Modifier.fillMaxWidth().heightIn(min=if(compact)66.dp else 72.dp)
            .padding(horizontal=17.dp,vertical=if(compact)9.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("ADM TECHNICS", color = MaterialTheme.colorScheme.inversePrimary,
                    fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
                Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.inverseOnSurface)
            }
            Image(painterResource(R.drawable.adm_logo), "ADM Technics logosu", Modifier.width(82.dp).height(48.dp))
        }
    }
}

@Composable
private fun AdmNavigation(selectedTab: Int, onTab: (Int) -> Unit) {
    val scroll=rememberScrollState()
    val density=LocalDensity.current
    val chrome = MaterialTheme.colorScheme.inverseSurface
    val navColor = if (chrome == BrandNavy) Color(0xFF0B1E2E) else chrome
    Surface(modifier=Modifier.testTag("adm-app-nav"),color=navColor){
        BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding()){
            val compact=maxWidth<350.dp
            val accessible=density.fontScale>1.2f
            val equalWidth=with(density){(maxWidth.roundToPx()/8).toDp()}
            val itemWidth=if(accessible)maxOf(equalWidth,56.dp*density.fontScale) else equalWidth
            val height=if(compact)65.dp else 70.dp
            val index=appTabs.indexOfFirst{it.id==selectedTab}.coerceAtLeast(0)
            LaunchedEffect(index,maxWidth,accessible){
                if(accessible){
                    val position=with(density){(itemWidth*index).toPx()}
                    val viewport=with(density){maxWidth.toPx()}
                    val end=position+with(density){itemWidth.toPx()}
                    if(position<scroll.value)scroll.scrollTo(position.toInt())
                    else if(end>scroll.value+viewport)scroll.scrollTo((end-viewport).toInt().coerceAtLeast(0))
                }
            }
            Row(Modifier.fillMaxWidth().then(if(accessible)Modifier.horizontalScroll(scroll) else Modifier).heightIn(min=height).padding(vertical=5.dp),
                horizontalArrangement=Arrangement.Center){
                appTabs.forEach{item->
                    val active=selectedTab==item.id
                    val accent=MaterialTheme.colorScheme.inversePrimary
                    val tint=if(active)accent else MaterialTheme.colorScheme.inverseOnSurface.copy(alpha=.8f)
                    Column(Modifier.width(itemWidth).testTag("adm-nav-"+item.id)
                        .heightIn(min=height-10.dp).semantics{selected=active}.clickable(role=Role.Tab){onTab(item.id)},
                        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically)){
                        Box(Modifier.size(if(compact)30.dp else 34.dp,28.dp).background(if(active)accent.copy(alpha=.17f)else Color.Transparent,RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center){
                            Icon(item.icon,null,Modifier.size(21.dp),tint=tint)
                        }
                        Text(item.title,fontSize=if(compact)8.sp else 9.sp,lineHeight=12.sp,maxLines=1,fontWeight=if(active)FontWeight.Bold else FontWeight.Medium,color=tint)
                    }
                }
            }
        }
    }
}
