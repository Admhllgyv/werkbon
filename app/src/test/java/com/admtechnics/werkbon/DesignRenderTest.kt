package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.admtechnics.werkbon.ui.theme.WerkbonTheme
import com.admtechnics.werkbon.ui.theme.getPrimaryColor
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Actual Compose UI rendered on Android/Robolectric, with isolated sample data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-rTR-w393dp-h820dp-port-notnight-mdpi")
@OptIn(ExperimentalRoborazziApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesignRenderTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var fixture: AppState

    @Before fun seedData() {
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val customers=listOf(
            Customer("Example contractor BE", "Example Street", "1", "1000", "Brussels", "BE", "BE0000000000", 49.25),
            Customer("Example contractor NL", "Example Road", "2", "1000 AA", "Amsterdam", "NL", "NL000000000B00", 46.25),
            Customer("Example direct customer", "Example Square", "3", "2000", "Antwerpen", "BE", "BE0000000001", 31.0, proformaRequired=false)
        )
        val projects=listOf(
            Project("TEST-101","North installation",customers[0].name,"Brussels"),
            Project("TEST-102","Dock installation",customers[1].name,"Amsterdam"),
            Project("TEST-103","Workshop upgrade",customers[2].name,"Antwerpen")
        )
        val (p1,p2,p3)=projects.map { "${it.code} - ${it.name}" }
        fixture=Store.defaults().copy(themeName="orange", compStreet="Example Lane", compHouseNumber="12", compZipCode="1000", compCity="Brussels",
            compBtw="BE0000000002", compEmail="office@example.test", compGsm="", compIban="", compBic="",
            workers=listOf(Worker("Example worker A",23.0),Worker("Example worker B",18.0),Worker("Example worker C",21.0),Worker("Example worker D",24.0)),
            customers=customers, projects=projects,
            proformas=listOf(Proforma("PF-TEST-014",p1,"23/11/2026",listOf(ProformaItem("Werkzaamheden",80.0,49.25)),year=2026,week=48,subtotal=3940.0),
                Proforma("PF-TEST-013",p2,"23/11/2026",listOf(ProformaItem("Werkzaamheden",48.0,46.25)),year=2026,week=48,subtotal=2220.0,reference="TEST-ORDER / TEST-102")),
            sentInvoices=listOf(SentInvoice("TEST-INVOICE-006","24/11/2026 16:30",customers[0].name,p1,3200.0,
                "TEST-REF / TEST-101",2026,47,projects[0].code,customers[0].btw)))
        val dayHours=listOf(listOf(8.0,7.5,7.5,7.5),List(4){8.0},List(4){8.0},listOf(7.5,7.5,7.5,7.75),listOf(6.0))
        val work=dayHours.flatMapIndexed { day, values -> values.mapIndexed { index,hours ->
            WorkEntry(day,when(day){0,3->p1;1,4->p2;else->p3},fixture.workers[index].name,420,45,420+45+(hours*60).toInt())
        } }
        WeekStore.save(ctx,(44..48).associate { week -> "2026-W$week" to work })
        ExpenseStore.save(ctx,mapOf("2026-W48" to listOf(Expense("example-1",0,p1,"Malzeme",123.45,""))))
        Store.save(ctx,fixture)
        WeekNav.year=2026; WeekNav.week=48
    }

    private fun launch(tab:Int,fontScale:Float=1f,persistChanges:Boolean=false) {
        compose.setContent {
            var state by remember { mutableStateOf(fixture) }
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,fontScale)) {
                WerkbonTheme(state) { WerkbonApp(state,initialTab=tab,onChange={updated->
                    if(persistChanges){val ctx=ApplicationProvider.getApplicationContext<Context>();Store.save(ctx,updated);state=Store.load(ctx)}else state=updated
                }) }
            }
        }
        compose.waitForIdle()
    }
    private fun capture(tab:Int,name:String,fontScale:Float=1f) {
        launch(tab,fontScale)
        if(tab==4)compose.onNodeWithText("Haftanın proformaları").assertExists()
        if (tab == 5) {
            compose.onNodeWithText("Proje seçin").performScrollTo().performClick()
            val project=fixture.projects.first()
            compose.onAllNodesWithText("${project.code} - ${project.name}").onLast().performClick()
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("build/outputs/design/$name.png")
    }
    @Test fun dashboard()=capture(7,"01-dashboard")
    @Test fun werkbon()=capture(0,"02-werkbon")
    @Test fun projects()=capture(3,"03-projects")
    @Test fun invoices()=capture(5,"04-invoices")
    @Test fun summary()=capture(1,"05-summary")
    private fun assertTeamTotalsVisible() {
        val band=compose.onNodeWithTag("weekly-summary").fetchSemanticsNode().boundsInRoot
        for(label in listOf("Aktif saha çalışanı","Kayıtlı çalışma","İşçilik cirosu","ADM katkısı")) {
            val node=compose.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode()
            val bounds=node.boundsInRoot
            assertTrue("$label is clipped by team band",bounds.height>0f && bounds.top>=band.top-.5f && bounds.bottom<=band.bottom+.5f)
        }
        val work=reportWork(WeekStore.load(ApplicationProvider.getApplicationContext<Context>())).filter{it.year==2026&&it.week==48}
        compose.onNodeWithText(money(reportAmount(fixture,work)-datedWorkforceCosts(fixture,work).total)).assertIsDisplayed()
        compose.onNodeWithText(money(reportAmount(fixture,reportWork(WeekStore.load(ApplicationProvider.getApplicationContext<Context>()))
            .filter { it.year==2026 && it.week==48 }))).assertIsDisplayed()
    }
    @Test fun teamHub() {
        launch(2); assertTeamTotalsVisible()
        compose.onRoot().captureRoboImage("build/outputs/design/06-team.png")
    }
    @Test @Config(qualifiers="tr-rTR-w360dp-h800dp-port-notnight-mdpi")
    fun teamTotalsVisibleWithLargeText() {
        launch(2,1.3f); assertTeamTotalsVisible()
        compose.onRoot().captureRoboImage("build/outputs/design/06-team-360-large-text.png")
    }
    private fun assertSharedPeriodGeometry() {
        val tags=listOf("adm-period","adm-period-previous","adm-period-next","adm-period-center","adm-period-icon",
            "adm-period-modes","adm-mode-week","adm-mode-month")
        fun geometry()=tags.map { tag->compose.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot }
        val weekly=geometry()
        val week=weekly[6]; val month=weekly[7]
        assertEquals("Both mode buttons must have exactly equal physical-pixel widths",week.width,month.width,0f)
        assertEquals("Both mode buttons must have exactly equal physical-pixel heights",week.height,month.height,0f)
        assertEquals("Weekly button starts on the shared left edge",weekly[5].left,week.left,0f)
        assertEquals("Monthly button ends on the shared right edge",weekly[5].right,month.right,0f)
        assertEquals(week.top,month.top,0f)
        assertTrue("The remainder pixel belongs in the center gap",month.left-week.right>=10f)
        compose.onNodeWithTag("adm-mode-month").performClick()
        compose.waitForIdle()
        assertEquals("Özet: month mode changed control geometry",weekly,geometry())
        compose.onNodeWithTag("adm-mode-week").performClick()
        compose.waitForIdle()
        assertEquals(weekly,geometry())
        compose.onNodeWithText("Ekip").performClick()
        compose.waitForIdle()
        assertEquals("Ekip and Özet must share period coordinates",weekly,geometry())
        compose.onNodeWithTag("adm-mode-month").performClick()
        compose.waitForIdle()
        assertEquals("Ekip: month mode changed control geometry",weekly,geometry())
    }
    @Test fun weekAndMonthControlsShareExactCoordinatesAcrossScreens() {
        launch(1); assertSharedPeriodGeometry()
    }
    @Test @Config(qualifiers="tr-rTR-w360dp-h800dp-port-notnight-mdpi")
    fun periodControlsRemainAlignedOnNarrowLargeTextScreen() {
        launch(1,1.3f); assertSharedPeriodGeometry()
    }

    @Test fun monthlyInsideSummary() {
        launch(1)
        compose.onNodeWithText("Aylık").performClick()
        compose.onNodeWithText("Aylık hafta dökümü").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/design/06-monthly.png")
    }
    @Test fun timewaxIsReachableWithoutAProviderAndReturnsToActualWeek(){
        launch(7)
        compose.onNodeWithText("Timewax").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Ekip bağlantısı kurulmamış.").assertExists()
        compose.onNodeWithText("Timewax erişimleri").assertIsNotEnabled()
        compose.onNodeWithText("Planlanan işler").assertDoesNotExist()
        captureScreenRoboImage("build/outputs/design/27-timewax-not-configured.png")
        // The shared tab row stays mounted; switching the calendar must not
        // replace the hub or reset the selected week.
        compose.onNodeWithTag("team-records-0").assertExists()
        compose.onNodeWithText("Ekip takvimine dön").assertDoesNotExist()
        compose.onNodeWithTag("team-calendar-actual").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").assertDoesNotExist()
        compose.onNodeWithText("BE · Belçika").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("2026 · Hafta 48").assertExists()
        compose.onNodeWithText("Kayıtlı çalışma").assertExists()
        compose.onNodeWithTag("team-calendar-timewax").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").performScrollTo().assertIsDisplayed()
    }
    @Test fun teamCalendarOpensFromHub() {
        launch(2)
        compose.onNodeWithText("Ekip takvimi").performScrollTo().performClick()
        compose.onNodeWithText("BE · Belçika").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/design/06-team-calendar.png")
    }
    @Test fun proforma()=capture(4,"07-proforma")
    @Test fun settings()=capture(6,"08-settings")
    @Test @Config(qualifiers="tr-rTR-w360dp-h800dp-port-notnight-mdpi")
    fun narrowWerkbon()=capture(0,"09-werkbon-360",1.0f)
    @Test @Config(qualifiers="tr-rTR-w360dp-h800dp-port-notnight-mdpi")
    fun largerTextInvoices()=capture(5,"10-invoices-360-large-text",1.3f)
    @Test fun weekSelectionSheet() {
        launch(7)
        compose.onNodeWithText("2026 · Hafta 48").performClick()
        compose.onNodeWithText("Haftayı göster").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/11-week-sheet.png")
    }
    @Test fun workEntryEditor() {
        launch(0)
        compose.onNodeWithText("Pazartesi").performClick()
        compose.onNode(hasText(fixture.workers.first().name) and hasContentDescription("Düzenle")).performScrollTo().performClick()
        compose.onNodeWithText("Çalışmayı düzenle").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/12-work-editor.png")
    }
    @Test fun customerEditor() {
        launch(6)
        compose.onNodeWithText("Müşteri firmaları").performClick()
        compose.onNodeWithText(fixture.customers.first().name).performClick()
        compose.onNodeWithText("Müşteri düzenle").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/14-customer-editor.png")
        compose.onNodeWithText("Müşteriyi kaydet").performScrollTo().assertIsDisplayed()
    }

    private fun assertApprovedHomeAndWerkbonChrome(){
        fun bounds(tag:String)=compose.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val header=bounds("adm-app-header");val nav=bounds("adm-app-nav")
        val home=bounds("weekly-summary")
        compose.onNodeWithText("Timewax").assertIsDisplayed()
        compose.onNodeWithText("Ekip portalı").assertIsDisplayed()
        compose.onNodeWithText("Haftalık durum").assertIsDisplayed()
        compose.onNodeWithText("ADM'ye kalan").assertIsDisplayed()
        compose.onNodeWithText("Werkbon").performClick();compose.waitForIdle()
        val work=bounds("weekly-summary")
        val workers=bounds("werkbon-worker-hours")
        assertEquals(work.left,workers.left,0.01f)
        assertEquals(work.right,workers.right,0.01f)
        assertTrue("Worker totals are below the main hours band",workers.top>=work.bottom)
        assertEquals("Common header is identical across pages",header,bounds("adm-app-header"))
        assertEquals("Common navigation is identical across pages",nav,bounds("adm-app-nav"))
        assertTrue("Approved Home hero has revenue rows; Werkbon has a compact hours hero",home.height>work.height)
        assertTrue("Home has two quick links above the period control",home.top>work.top)
        compose.onNodeWithText("Haftalık toplam").assertIsDisplayed()
    }
    @Test fun dashboardAndWerkbonShareChromeAndFollowApprovedDistinctHeroLayouts(){
        launch(7);assertApprovedHomeAndWerkbonChrome()
        val widths=(0..7).map{compose.onNodeWithTag("adm-nav-"+it,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot.width}
        assertTrue("Eight visible equal navigation tracks",widths.all{it>0&&kotlin.math.abs(it-widths.first())<=1f})
    }
    @Test @Config(qualifiers="tr-rTR-w360dp-h800dp-port-notnight-mdpi")
    fun summaryAlignmentAlsoHoldsWithLargeText(){
        launch(7,1.3f);assertApprovedHomeAndWerkbonChrome()
        captureScreenRoboImage("build/outputs/design/20-werkbon-large-text.png")
    }
    @Test fun approvedHtmlChartAndSeparateWorkDayCards(){
        launch(7)
        compose.onNodeWithTag("adm-hour-chart").performScrollTo().assertIsDisplayed()
        val maximum=WeekStore.load(ApplicationProvider.getApplicationContext<Context>())["2026-W48"].orEmpty()
            .groupBy{it.day}.values.maxOfOrNull{rows->rows.sumOf{it.hours()}}?:0.0
        val top=maxOf(2.0,kotlin.math.ceil(maximum/6.0)*2.0)*3.0
        compose.onNodeWithTag("adm-chart-tick-0").assertTextEquals(hoursText(top))
        compose.onNodeWithTag("adm-chart-tick-3").assertTextEquals(hoursText(0.0))
        compose.onNodeWithText("Werkbon").performClick();compose.waitForIdle()
        val monday=compose.onNodeWithTag("work-day-0",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val tuesday=compose.onNodeWithTag("work-day-1",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        assertEquals(monday.width,tuesday.width,0f)
        assertTrue("Days are separate cards, not divider-only rows",tuesday.top-monday.bottom>=10f)
    }

    @Test fun allEightMainPagesShareChrome(){
        launch(7)
        fun bounds(tag:String)=compose.onNodeWithTag(tag,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val header=bounds("adm-app-header");val nav=bounds("adm-app-nav")
        assertEquals(72f,header.height,0f)
        assertEquals(750f,nav.top,0f)
        assertEquals(70f,nav.height,0f)
        for(tab in 0..7){
            compose.onNodeWithTag("adm-nav-"+tab,useUnmergedTree=true).performClick()
            compose.waitForIdle()
            assertEquals("Header differs on tab "+tab,header,bounds("adm-app-header"))
            assertEquals("Navigation differs on tab "+tab,nav,bounds("adm-app-nav"))
        }
    }

    @Test fun bestellingCenterVisibleEvenBeforeCustomerTrackingIsEnabled(){
        assertTrue(BestellingMailMatching.tracked(fixture).isEmpty())
        launch(4)
        compose.onNodeWithText("Bestelling e-postaları").assertDoesNotExist()
        compose.onNodeWithTag("adm-nav-5",useUnmergedTree=true).performClick()
        compose.onNodeWithText("Bestelling e-postaları").performScrollTo().performClick()
        compose.onNodeWithText("Müşteri bazında posta takibi kapalı. Bu durumda e-posta adayları gösterilmez veya tarama başlatılmaz.").assertExists()
        compose.onNodeWithText("Postayı yenile").assertDoesNotExist()
        compose.onNodeWithText("Bestelling PDF seç").assertIsEnabled()
        captureScreenRoboImage("build/outputs/design/29-bestelling.png")
        compose.onNodeWithText("Bestelling PDF seç").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Fatura oluştur").assertExists()
        compose.onNodeWithText("Bestelling e-postaları").performScrollTo().performClick()
        compose.onNodeWithText("Müşteri bazında posta takibi kapalı. Bu durumda e-posta adayları gösterilmez veya tarama başlatılmaz.").assertExists()
        compose.onNodeWithText("Bestelling PDF seç").assertIsEnabled()
    }

    @Test fun leavingHomeShowsOnlyTheSelectedScreenWithoutWaitingForAnAnimation(){
        launch(7)
        compose.onNodeWithText("Hızlı işlemler").assertExists()
        compose.mainClock.autoAdvance=false
        try{
            compose.onNodeWithTag("adm-nav-3",useUnmergedTree=true).performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("Hızlı işlemler").assertDoesNotExist()
            compose.onNodeWithText("Yeni proje ekle").assertExists()
        }finally{compose.mainClock.autoAdvance=true}
    }

    @Test fun approvedHomeActionsAndOperationsAreReachable(){
        launch(7)
        compose.onNodeWithText("Çalışma ekle").assertDoesNotExist()
        compose.onNodeWithText("Fiş ekle").assertDoesNotExist()
        compose.onNodeWithText("Werkbon PDF").assertExists()
        compose.onNodeWithText("Bekleyen onaylar").performScrollTo().performClick()
        compose.onNodeWithText("İzin talepleri").assertExists()
        compose.onNodeWithText("Kapatılan Bestelling kayıtları").assertDoesNotExist()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithText("Ekip").performClick()
        compose.onNodeWithTag("team-records-6").performScrollTo().performClick()
        // The tile and sheet header intentionally share their label.
        compose.onNode(hasText("İmzalar") and !hasClickAction()).assertIsDisplayed()
        compose.onNodeWithText("Yalnız imza isteyen müşterilerin çalışma dönemleri.",substring=true).assertExists()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNode(hasText("İmzalar") and !hasClickAction()).assertDoesNotExist()
        compose.onNodeWithTag("team-records-6").assertIsDisplayed()
    }

    @Test fun homePortalSheetLinksToTheActualConnectionForm() {
        launch(7)
        compose.onNodeWithText("Ekip portalı").performClick()
        compose.onNodeWithText("Ekip sayfası").assertIsDisplayed()
        compose.onNodeWithText("Ekip portalı henüz bağlı değil.").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/35-home-portal-sheet.png")
        compose.onNodeWithText("Portal bağlantısını kur").performClick()
        compose.onNodeWithText("Güvenli bağlantı kur").assertExists()
        compose.onNodeWithText("Ekip sunucusu").assertExists()
    }

    @Test fun homeApprovalShortcutsOpenTheirOwnTeamScreens() {
        launch(7)
        compose.onNodeWithText("Bekleyen onaylar").performScrollTo().performClick()
        compose.onNodeWithText("Düzeltme ve iptal").performScrollTo().performClick()
        compose.onNode(hasText("İade / iptal") and !hasClickAction()).assertIsDisplayed()
        compose.onNodeWithTag("team-records-7").assertExists()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNode(hasText("İade / iptal") and !hasClickAction()).assertDoesNotExist()
        compose.onNodeWithTag("adm-nav-7",useUnmergedTree=true).performClick()
        compose.onNodeWithText("Bekleyen onaylar").performScrollTo().performClick()
        compose.onNodeWithText("İmzalar").performScrollTo().performClick()
        compose.onNode(hasText("İmzalar") and !hasClickAction()).assertIsDisplayed()
        compose.onNodeWithText("Yalnız imza isteyen müşterilerin çalışma dönemleri.",substring=true).assertExists()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNode(hasText("İmzalar") and !hasClickAction()).assertDoesNotExist()
        compose.onNodeWithTag("team-records-6").assertExists()
    }

    @Test fun themeControlsAreInsideTheirSectionAndChromeCanBeChanged() {
        launch(6)
        compose.onAllNodesWithContentDescription("Turuncu").assertCountEquals(0)
        compose.onNodeWithText("Tema ayarları").performClick()
        compose.onNodeWithContentDescription("Turuncu").assertIsDisplayed()
        compose.onNodeWithText("Başlık ve alt menü").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("#173D35")
        compose.onNodeWithText("Rengi uygula").performScrollTo().performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/design/21-theme-controls.png")
        compose.onNodeWithText("Başlık ve alt menü").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).assertTextEquals("#173D35")
        captureScreenRoboImage("build/outputs/design/22-color-editor.png")
    }

    @Test fun companyLogoHasAnActualThumbnail() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val logo = java.io.File(ctx.filesDir, "company_logo.png")
        ctx.resources.openRawResource(R.drawable.adm_logo).use { input -> logo.outputStream().use { input.copyTo(it) } }
        fixture = fixture.copy(compLogoPath = logo.absolutePath)
        launch(6)
        compose.onNodeWithText("Firma bilgilerim").performClick()
        compose.onNodeWithContentDescription("Seçili firma logosu").assertIsDisplayed()
        compose.onNodeWithText("Kayıtlı firma logonuz").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/23-company-logo.png")
    }

    @Test fun workerManagementMovesToSettingsAndKeepsEkipReadOnly() {
        launch(6)
        val menu = listOf("Firma bilgilerim", "Çalışanlar", "Müşteri firmaları", "Gider kategorileri", "Tema ayarları")
        val positions = menu.map { label ->
            compose.onNodeWithText(label).performScrollTo().fetchSemanticsNode().boundsInRoot.top
        }
        assertTrue(positions.zipWithNext().all { (a,b) -> a < b })
        compose.onNodeWithText("Çalışanlar").performScrollTo().performClick()
        compose.onNodeWithText("Çalışan ekle").assertIsDisplayed()
        compose.onNodeWithText("Portal senkronizasyonu").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("WhatsApp hatırlatma saatleri").performScrollTo().performClick()
        compose.onNodeWithText("Hatırlatma düzeni").assertIsDisplayed()
        compose.onNodeWithContentDescription("Çalışan ayarlarına dön").performClick()
        compose.onNodeWithText("Çalışan ekle").assertIsDisplayed()
        compose.onNodeWithText("Ekip").performClick()
        compose.onAllNodesWithText("Portal senkronizasyonu").assertCountEquals(0)
        compose.onAllNodesWithText("Hesaplar ve senkronizasyon").assertCountEquals(0)
        compose.onAllNodesWithText("Çalışan ekle").assertCountEquals(0)
        compose.onNodeWithText("Gelen kayıtlar").performScrollTo().assertIsDisplayed()
    }

    @Test fun reminderRosterIsVisibleWithoutPortalConnection(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        TeamCredentials.clear(ctx)
        val retired=fixture.workers.last()
        fixture=fixture.copy(workers=fixture.workers.dropLast(1)+TeamStaffRoster.retire(retired,null))
        Store.save(ctx,fixture)
        launch(6)
        compose.onNodeWithText("Çalışanlar").performClick()
        compose.onNodeWithText("WhatsApp hatırlatma saatleri").performScrollTo().performClick()
        compose.onNodeWithText("Kişiye özel saatler").assertExists()
        compose.onNodeWithText(fixture.workers.first().name).assertExists()
        compose.onNodeWithText(retired.name).assertDoesNotExist()
        compose.onNodeWithText("Portal bağlantısını aç").performScrollTo().performClick()
        compose.onNodeWithText("Güvenli bağlantı kur").assertExists()
    }

    @Test fun workerWithSavedPortalLinkCanBeRetiredWithoutConnection(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val person=fixture.workers.last()
        TeamWorkerLinks.confirm(ctx,"https://team.example.test",mapOf(person.name to "account-a"))
        launch(6,persistChanges=true)
        compose.onNodeWithText("Çalışanlar").performClick()
        compose.onNodeWithText(person.name).performScrollTo().performClick()
        compose.onNodeWithText("Çalışanı sil").performScrollTo().performClick()
        compose.onNodeWithText("Sil").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Çalışan ekle").assertExists()
        compose.onNodeWithText(person.name).assertDoesNotExist()
        val saved=Store.load(ctx).workers.single{it.name==person.name}
        assertFalse(saved.profile.active)
        assertNotNull(saved.profile.portalRetirement)
        assertEquals(person.payTerms,saved.payTerms)
    }

    @Test fun retiredWorkersStayHiddenAndKeepTheirHistoricalPay(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        TeamCredentials.clear(ctx)
        val old=fixture.workers.last()
        val retired=TeamStaffRoster.retire(old,null)
        fixture=fixture.copy(workers=fixture.workers.dropLast(1)+retired)
        Store.save(ctx,fixture)
        launch(6,persistChanges=true)
        compose.onNodeWithText("Çalışanlar").performClick()
        compose.onNodeWithText(old.name).assertDoesNotExist()
        compose.onNodeWithText("Eski çalışanı geri aç").assertDoesNotExist()
        compose.onNodeWithText("Çalışan ekle").assertExists()
        assertEquals(retired,Store.load(ctx).workers.single{it.name==old.name})
        assertEquals(old.payTerms,retired.payTerms)
    }
    @Test fun salarySameDateCanBeSavedReopenedAndReadFromDisk(){
        val ctx=ApplicationProvider.getApplicationContext<Context>()
        val today=java.time.LocalDate.now().toString()
        val old=WorkerPayTerm(today,WorkerPayKind.OWNER,salaryEnabled=true)
        val person=fixture.workers.first().copy(payTerms=listOf(old))
        fixture=fixture.copy(workers=listOf(person)+fixture.workers.drop(1))
        Store.save(ctx,fixture)
        launch(6,persistChanges=true)
        compose.onNodeWithText("Çalışanlar").performClick()
        compose.onNodeWithText(person.name).performClick()
        compose.onNodeWithText("Ücret ve maliyet").performScrollTo().performClick()
        for((tag,value) in listOf("pay-salary" to "1600","pay-extra" to "125","pay-meal" to "150")){
            compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)),useUnmergedTree=true).performScrollTo().performTextReplacement(value)
        }
        compose.onNodeWithText("Ücret bilgilerini kaydet").performScrollTo().performClick()
        compose.onNodeWithText("Düzeltmeyi kaydet").performClick()
        compose.waitForIdle()
        val loaded=Store.load(ctx).workers.first()
        assertEquals(1875.0,WorkerPay.at(loaded,java.time.LocalDate.now())!!.monthly,.001)
        assertEquals(old,loaded.payRevisions.single().previous)
        compose.onNodeWithText("Ücret ve maliyet").performScrollTo().performClick()
        compose.onNodeWithText("Bugün geçerli ücret").assertExists()
        compose.onNodeWithText(money(1875.0)+" / ay").assertExists()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("pay-salary")),useUnmergedTree=true).assertTextEquals("1600.0")
        captureScreenRoboImage("build/outputs/design/26-salary-saved.png")
    }
    @Test fun rootSettingsAndConnectionDestinationsAreDistinct(){
        launch(6)
        for((label,body) in listOf("Firma bilgilerim" to "Firma kimliği","Çalışanlar" to "Çalışan ekle",
            "Müşteri firmaları" to "Yeni müşteri ekle","Gider kategorileri" to "Kategori ekle","Tema ayarları" to "Renk paletiniz",
            "Yedekleme" to "Otomatik yedekleme","Billit entegrasyonu" to "Billit bağlantısı","Uygulama bilgisi" to "Ortak tasarım sistemi")){
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.onNodeWithText(body).assertExists()
            compose.onNodeWithContentDescription("Tüm ayarlar").performClick()
        }
        compose.onNodeWithText("Bağlantılar").performScrollTo().performClick()
        compose.onRoot().captureRoboImage("build/outputs/design/31-connections.png")
        compose.onNodeWithText("Ekip portalı").performScrollTo().performClick()
        compose.onNodeWithText("Ekip bağlantısı").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/design/32-portal-connection.png")
        compose.onNodeWithText("Projeleri ve saatleri siteye eşitle").assertDoesNotExist()
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("Senkronizasyon").performScrollTo().performClick()
        compose.onNodeWithText("Hesaplar ve senkronizasyon").assertExists()
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("Timewax").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/design/33-timewax-connection.png")
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("Bestelling e-postaları").performScrollTo().performClick()
        compose.onNodeWithText("Posta durumunu yenile").assertExists()
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("WhatsApp sekreteri").performScrollTo().performClick()
        compose.onNodeWithText("Bağlantı durumu").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/design/34-whatsapp-secretary.png")
    }
    @Test fun unlinkedWorkerSectionsStayOnTheirOwnScreens(){
        launch(6)
        compose.onNodeWithText("Çalışanlar").performClick()
        compose.onNodeWithText(fixture.workers.first().name).performClick()
        for((label,body) in listOf(
            "Web hesabı" to "Bu kişinin portal kullanıcı hesabı ve giriş bilgileri burada yönetilir.",
            "Müşteri yetkileri" to "Bu kişiye ait BE/NL müşteri ve proje erişimleri burada yönetilir.",
            "Timewax erişimi" to "Bu kişiye ait salt okunur planlama erişimi burada yönetilir.",
            "WhatsApp ve hatırlatmalar" to "Bu kişiye ait telefon, iletişim izni ve hatırlatmalar burada yönetilir.")){
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.onNodeWithText(body).assertExists()
            compose.onNodeWithText("Projeleri ve saatleri siteye eşitle").assertDoesNotExist()
            compose.onNodeWithContentDescription("Kapat").performClick()
            compose.waitForIdle()
        }
    }
    @Test fun singleWorkerCardShowsPersonalPayAccessAndWorkDefaults(){
        launch(6)
        compose.onNodeWithText("Çalışanlar").performClick()
        compose.onNodeWithText(fixture.workers.first().name).performClick()
        compose.onNodeWithText("Kişisel bilgiler").assertExists()
        compose.onNodeWithText("Ücret ve maliyet").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Web hesabı").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Timewax erişimi").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Çalışma düzeni").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Çalışanı sil").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Kişisel bilgiler").performScrollTo()
        captureScreenRoboImage("build/outputs/design/25-worker-card.png")
    }
    @Test fun existingCustomerCanDisableProformaRequirement() {
        launch(6)
        compose.onNodeWithText("Müşteri firmaları").performClick()
        compose.onNodeWithText(fixture.customers.first().name).performClick()
        compose.onNodeWithText("Proforma gerekli").performScrollTo().performClick()
        compose.onNodeWithText("Proforma gerekmez. Fatura gönderim kontrolü sizde kalır.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Müşteriyi kaydet").performScrollTo().performClick()
        compose.onNodeWithText(fixture.customers.first().name).performClick()
        compose.onNodeWithText("Proforma gerekmez. Fatura gönderim kontrolü sizde kalır.").performScrollTo().assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/24-customer-no-approval.png")
    }

}
