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
        val p1="E260315 - Kruidvat Groningen"
        val p2="E260111 - ICI Paris XL Nieuwpoort"
        val p3="E260320 - Kruidvat Hasselt"
        val customers=listOf(
            Customer("FRIED VAN DE LAAR TOTAALTECHNIEK BE","Handelsweg","1","5683 PS","Best","NL","BE1004539918",46.61),
            Customer("FRIED VAN DE LAAR TOTAALTECHNIEK NL","Handelsweg","1","5683 PS","Best","NL","NL857297582B02",46.61),
            Customer("GÖZEN","Voorbeeldstraat","12","3500","Hasselt","BE","BE0123456789",32.0,proformaRequired=false)
        )
        fixture=Store.defaults().copy(themeName="orange", compStreet="Voorbeeldstraat", compHouseNumber="12", compZipCode="3500", compCity="Hasselt",
            compBtw="BE0123456789", compEmail="info@ornek.test", compGsm="", compIban="", compBic="",
            workers=listOf(Worker("Adem",25.0),Worker("Melih",20.0),Worker("Hasan",20.0),Worker("Ahmet",22.0)),
            customers=customers,projects=listOf(Project("E260315","Kruidvat Groningen",customers[0].name,"Groningen"),Project("E260111","ICI Paris XL Nieuwpoort",customers[1].name,"Nieuwpoort"),Project("E260320","Kruidvat Hasselt",customers[0].name,"Hasselt")),
            proformas=listOf(Proforma("PF-2026-014",p1,"23/11/2026",listOf(ProformaItem("Werkzaamheden",84.75,46.61)),year=2026,week=48,subtotal=3950.20),
                Proforma("PF-2026-013",p2,"23/11/2026",listOf(ProformaItem("Werkzaamheden",48.0,46.61)),year=2026,week=48,subtotal=2237.28,reference="BE261824 / E260111")),
            sentInvoices=listOf(SentInvoice("2026W47-01-006","24/11/2026 16:30",customers[0].name,p1,3200.0,"BE261776 / E260315",2026,47,"E260315","BE1004539918")))
        val dayHours=listOf(listOf(11.0,10.5,10.5,10.5),List(4){10.0},List(4){10.0},listOf(10.5,10.5,10.5,10.75),listOf(8.0))
        val work=dayHours.flatMapIndexed { day, values -> values.mapIndexed { index,hours ->
            WorkEntry(day,when(day){0,3->p1;1,4->p2;else->p3},fixture.workers[index].name,420,45,420+45+(hours*60).toInt())
        } }
        WeekStore.save(ctx,(44..48).associate { week -> "2026-W$week" to work })
        ExpenseStore.save(ctx,mapOf("2026-W48" to listOf(Expense("example-1",0,p1,"Malzeme",220.64,""))))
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
        if (tab == 4 || tab == 5) {
            compose.onNodeWithText("Proje seçin").performClick()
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
        compose.onNodeWithText("Timewax · Salt okunur planlama").assertIsDisplayed()
        compose.onNodeWithText("Ekip bağlantısı kurulmamış.").assertExists()
        compose.onNodeWithText("Timewax erişimleri").assertIsNotEnabled()
        compose.onNodeWithText("Planlanan işler").assertDoesNotExist()
        captureScreenRoboImage("build/outputs/design/27-timewax-not-configured.png")
        compose.onNodeWithText("Ekip takvimine dön").performClick()
        compose.onNodeWithText("2026 · Hafta 48").assertExists()
        compose.onNodeWithText("Kayıtlı çalışma").assertExists()
        compose.onNodeWithText("Timewax").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").assertIsDisplayed()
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
        compose.onNodeWithText("Adem").performClick()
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
        compose.onNodeWithText("Bestelling e-postaları").performScrollTo().performClick()
        compose.onNodeWithText("Müşteri bazında posta takibi kapalı. Bu durumda e-posta adayları gösterilmez veya tarama başlatılmaz.").assertExists()
        compose.onNodeWithText("Postayı yenile").assertDoesNotExist()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithTag("adm-nav-5",useUnmergedTree=true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Bestelling e-postaları").performScrollTo().performClick()
        compose.onNodeWithText("Müşteri bazında posta takibi kapalı. Bu durumda e-posta adayları gösterilmez veya tarama başlatılmaz.").assertExists()
    }

    @Test fun approvedHomeActionsAndOperationsAreReachable(){
        launch(7)
        compose.onNodeWithText("Bekleyen onaylar").performScrollTo().performClick()
        compose.onNodeWithText("İzin talepleri").assertExists()
        compose.onNodeWithContentDescription("Kapat").performClick()
        compose.onNodeWithText("Ekip").performClick()
        compose.onNodeWithText("İmzalar").performScrollTo().performClick()
        compose.onNodeWithText("İmzalar").assertExists()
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
        compose.onNodeWithText("Hesaplar ve senkronizasyon").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("WhatsApp hatırlatma saatleri").performScrollTo().performClick()
        compose.onNodeWithText("Hatırlatma düzeni").assertIsDisplayed()
        compose.onNodeWithContentDescription("Çalışan ayarlarına dön").performClick()
        compose.onNodeWithText("Çalışan ekle").assertIsDisplayed()
        compose.onNodeWithText("Ekip").performClick()
        compose.onAllNodesWithText("Hesaplar ve senkronizasyon").assertCountEquals(0)
        compose.onAllNodesWithText("Çalışan ekle").assertCountEquals(0)
        compose.onNodeWithText("Gelen kayıtlar").performScrollTo().assertIsDisplayed()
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
        for((tag,value) in listOf("pay-salary" to "1800","pay-extra" to "200","pay-meal" to "220")){
            compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag)),useUnmergedTree=true).performScrollTo().performTextReplacement(value)
        }
        compose.onNodeWithText("Ücret bilgilerini kaydet").performScrollTo().performClick()
        compose.onNodeWithText("Düzeltmeyi kaydet").performClick()
        compose.waitForIdle()
        val loaded=Store.load(ctx).workers.first()
        assertEquals(2220.0,WorkerPay.at(loaded,java.time.LocalDate.now())!!.monthly,.001)
        assertEquals(old,loaded.payRevisions.single().previous)
        compose.onNodeWithText("Ücret ve maliyet").performScrollTo().performClick()
        compose.onNodeWithText("Bugün geçerli ücret").assertExists()
        compose.onNodeWithText(money(2220.0)+" / ay").assertExists()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("pay-salary")),useUnmergedTree=true).assertTextEquals("1800.0")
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
        compose.onNodeWithText("Ekip portalı").performScrollTo().performClick()
        compose.onNodeWithText("Ekip bağlantısı").assertExists()
        compose.onNodeWithText("Projeleri ve saatleri siteye eşitle").assertDoesNotExist()
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("Senkronizasyon").performScrollTo().performClick()
        compose.onNodeWithText("Hesaplar ve senkronizasyon").assertExists()
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("Timewax").performScrollTo().performClick()
        compose.onNodeWithText("Timewax · Salt okunur planlama").assertExists()
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("Bestelling e-postaları").performScrollTo().performClick()
        compose.onNodeWithText("Posta durumunu yenile").assertExists()
        compose.onNodeWithContentDescription("Bağlantılara dön").performClick()
        compose.onNodeWithText("WhatsApp sekreteri").performScrollTo().performClick()
        compose.onNodeWithText("Bağlantı durumu").assertExists()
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
        compose.onNodeWithText("Pasife al").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Kişisel bilgiler").performScrollTo()
        captureScreenRoboImage("build/outputs/design/25-worker-card.png")
    }
    @Test fun existingCustomerCanOptOutOfApproval() {
        launch(6)
        compose.onNodeWithText("Müşteri firmaları").performClick()
        compose.onNodeWithText(fixture.customers.first().name).performClick()
        compose.onNodeWithText("Proforma onayı gerekli").performScrollTo().performClick()
        compose.onNodeWithText("Proforma gerekmez. Fatura gönderim kontrolü sizde kalır.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Müşteriyi kaydet").performScrollTo().performClick()
        compose.onNodeWithText(fixture.customers.first().name).performClick()
        compose.onNodeWithText("Proforma gerekmez. Fatura gönderim kontrolü sizde kalır.").performScrollTo().assertIsDisplayed()
        captureScreenRoboImage("build/outputs/design/24-customer-no-approval.png")
    }

}
