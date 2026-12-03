package com.admtechnics.werkbon

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = BrandNavy.toArgb()
        window.navigationBarColor = BrandNavy.toArgb()
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            val ctx = applicationContext
            var state by remember {
                val loaded = Store.load(ctx)
                // The approved redesign opens in its orange palette once; subsequent choices persist.
                val preferences = ctx.getSharedPreferences("adm_visual_preferences", MODE_PRIVATE)
                val refreshed = if (!preferences.getBoolean("design_v2_applied", false)) {
                    preferences.edit().putBoolean("design_v2_applied", true).apply()
                    loaded.copy(themeName = "orange").also { Store.save(ctx, it) }
                } else loaded
                mutableStateOf(refreshed)
            }
            WerkbonTheme(primaryColor = getPrimaryColor(state.themeName)) {
                WerkbonApp(state) { updated -> state = updated; Store.save(ctx, updated) }
            }
        }
    }
}

private data class AppTab(val id: Int, val title: String, val heading: String, val icon: ImageVector)
private val appTabs = listOf(
    AppTab(7, "Ana sayfa", "İş Yönetimi", Icons.Default.Home),
    AppTab(0, "Werkbon", "Werkbon", Icons.Default.Assignment),
    AppTab(1, "Özet", "Özet", Icons.Default.BarChart),
    AppTab(2, "Aylık", "Aylık", Icons.Default.CalendarMonth),
    AppTab(3, "Projeler", "Projeler", Icons.Default.Folder),
    AppTab(4, "Proforma", "Proforma", Icons.Default.Description),
    AppTab(5, "Faturalar", "Faturalar", Icons.Default.ReceiptLong),
    AppTab(6, "Ayarlar", "Ayarlar", Icons.Default.Settings)
)

@Composable
fun WerkbonApp(state: AppState, initialTab: Int = 7, onChange: (AppState) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) { BackupManager.autoBackupIfNeeded(ctx) }
    BackHandler(enabled = tab != 7) { focus.clearFocus(); tab = 7 }
    val heading = appTabs.firstOrNull { it.id == tab }?.heading ?: "İş Yönetimi"
    Scaffold(containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AdmAppHeader(heading) },
        bottomBar = { AdmNavigation(tab) { focus.clearFocus(); tab = it } }) { padding ->
        Crossfade(targetState = tab, animationSpec = tween(160), label = "Sayfa geçişi",
            modifier = Modifier.fillMaxSize().padding(padding).imePadding()) { visibleTab ->
            when (visibleTab) {
                0 -> WerkbonScreen(state, "Werkbon")
                1 -> OzetScreen(state, "Özet")
                2 -> AylikRaporScreen(state, "Aylık")
                3 -> ProjectsScreen(state, onChange)
                4 -> ProformaScreen(state, onChange, "Proforma")
                5 -> InvoicesScreen(state, onChange, "Faturalar")
                6 -> SettingsScreen(state, onChange, "Ayarlar")
                else -> DashboardScreen(state) { focus.clearFocus(); tab = it }
            }
        }
    }
}

@Composable
fun AdmAppHeader(title: String) {
    Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(BrandNavyLight, BrandNavy))).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 17.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("ADM TECHNICS", color = MaterialTheme.colorScheme.inversePrimary,
                    fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
                Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White)
            }
            Image(painterResource(R.drawable.adm_logo), "ADM Technics logosu", Modifier.width(78.dp).height(46.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .08f)))
    }
}

@Composable
private fun AdmNavigation(selectedTab: Int, onTab: (Int) -> Unit) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    Surface(color = BrandNavy, shadowElevation = 12.dp) {
        BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding()) {
            val minimumWidth = 48.dp * density.fontScale.coerceAtLeast(1f)
            val itemWidth = (maxWidth / appTabs.size).coerceIn(minimumWidth, 86.dp.coerceAtLeast(minimumWidth))
            val index = appTabs.indexOfFirst { it.id == selectedTab }.coerceAtLeast(0)
            LaunchedEffect(index, maxWidth) {
                val position = with(density) { (itemWidth * index).toPx() }
                val viewport = with(density) { maxWidth.toPx() }
                val end = position + with(density) { itemWidth.toPx() }
                if (position < scroll.value) scroll.animateScrollTo(position.toInt())
                else if (end > scroll.value + viewport) scroll.animateScrollTo((end - viewport).toInt().coerceAtLeast(0))
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(vertical = 5.dp), horizontalArrangement = Arrangement.Center) {
                appTabs.forEach { item ->
                    val isSelected = selectedTab == item.id
                    val accent = MaterialTheme.colorScheme.inversePrimary
                    val tint = if (isSelected) accent else Color(0xFFCED9E1)
                    Column(Modifier.width(itemWidth).heightIn(min = 54.dp).semantics { selected = isSelected }
                        .clickable(role = Role.Tab) { onTab(item.id) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                        Box(Modifier.size(36.dp, 28.dp).background(if (isSelected) accent.copy(alpha = .17f) else Color.Transparent,
                            RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                            Icon(item.icon, null, Modifier.size(20.dp), tint = tint)
                        }
                        Text(item.title, fontSize = 9.sp, lineHeight = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium, color = tint, maxLines = 1)
                    }
                }
            }
        }
    }
}
