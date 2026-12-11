package com.admtechnics.werkbon

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.IsoFields
import java.util.Locale

/** Shared visual primitives. Every screen uses the same dimensions, type and surfaces. */
@Composable
fun AdmScreen(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), content = content
    )
}

@Composable
fun AdmCard(modifier: Modifier = Modifier, padding: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shadowElevation = 0.dp) {
        Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(if (padding == 0.dp) 0.dp else 10.dp), content = content)
    }
}

@Composable
fun AdmSection(title: String, icon: ImageVector? = null, actionLabel: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(7.dp))
        }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        if (actionLabel != null) {
            TextButton(onClick = onAction, contentPadding = PaddingValues(start = 8.dp, end = 0.dp)) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp))
            }
        }
    }
}

@Composable
fun AdmIcon(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 34.dp) {
    Box(modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(size * .58f), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun AdmAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
              icon: ImageVector? = null, primary: Boolean = true, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val background = if (!enabled) colors.surfaceVariant else if (primary) colors.primary else colors.surface
    val foreground = if (!enabled) colors.onSurfaceVariant.copy(alpha = .65f) else if (primary) colors.onPrimary else colors.onSurface
    Surface(onClick = onClick, enabled = enabled, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp),
        shape = RoundedCornerShape(12.dp), color = background, contentColor = foreground,
        border = if (!primary && enabled) BorderStroke(1.dp, colors.outlineVariant) else null) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(18.dp), tint = if (primary) foreground else colors.primary)
                Spacer(Modifier.width(7.dp))
            }
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun AdmField(label: String, value: String, onValue: (String) -> Unit, modifier: Modifier = Modifier,
             icon: ImageVector? = null, keyboardType: KeyboardType = KeyboardType.Text,
             secret: Boolean = false, multiline: Boolean = false, placeholder: String = "") {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var visible by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        BasicTextField(
            value = value, onValueChange = onValue,
            modifier = Modifier.fillMaxWidth().heightIn(min = if (multiline) 88.dp else 48.dp),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            interactionSource = interaction, singleLine = !multiline,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
            cursorBrush = SolidColor(colors.primary),
            decorationBox = { inner ->
                Surface(shape = RoundedCornerShape(11.dp), color = colors.surfaceVariant.copy(alpha = .34f),
                    border = BorderStroke(if (focused) 1.5.dp else 1.dp, if (focused) colors.primary else colors.outlineVariant)) {
                    Row(Modifier.padding(start = 12.dp, end = if (secret) 2.dp else 12.dp, top = 11.dp, bottom = 11.dp),
                        verticalAlignment = if (multiline) Alignment.Top else Alignment.CenterVertically) {
                        if (icon != null) {
                            Icon(icon, null, Modifier.size(19.dp), tint = colors.primary)
                            Spacer(Modifier.width(9.dp))
                        }
                        Box(Modifier.weight(1f)) {
                            if (value.isEmpty()) Text(placeholder.ifEmpty { label }, style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant.copy(alpha = .72f))
                            inner()
                        }
                        if (secret) {
                            IconButton(onClick = { visible = !visible }, modifier = Modifier.size(28.dp)) {
                                Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    if (visible) "Gizle" else "Göster", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdmSheet(title: String, onDismiss: () -> Unit, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val config = LocalConfiguration.current
    val compact = config.screenWidthDp <= 350
    val innerPadding = if (compact) 12.dp else 16.dp
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState,
        modifier = Modifier.heightIn(max = config.screenHeightDp.dp * .91f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = MaterialTheme.colorScheme.background,
        tonalElevation = 0.dp, dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 7.dp).size(37.dp, 4.dp)
                .background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=4.dp,bottom=13.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize=if(compact)21.sp else 23.sp))
                    if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onDismiss, modifier=Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, "Kapat", Modifier.size(22.dp))
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = innerPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
fun AdmConfirm(title: String, message: String, confirmLabel: String, onConfirm: () -> Unit,
               onDismiss: () -> Unit, destructive: Boolean = false) {
    AdmSheet(title, onDismiss) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AdmIcon(if (destructive) Icons.Default.DeleteOutline else Icons.Default.Info)
            Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AdmAction("Vazgeç", onDismiss, Modifier.weight(1f), primary = false)
            AdmAction(confirmLabel, onConfirm, Modifier.weight(1f), if (destructive) Icons.Default.DeleteOutline else Icons.Default.Check)
        }
    }
}

@Composable
fun Picker(label: String, value: String, options: List<String>, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Surface(onClick = { open = true }, modifier = modifier.heightIn(min = 48.dp),
        color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(11.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val glyph = when {
                label.contains("Yıl", true) || label.contains("Ay", true) || label.contains("Hafta", true) -> Icons.Default.CalendarMonth
                label.contains("Müşteri", true) || label.contains("Firma", true) -> Icons.Default.Business
                label.contains("Çalışan", true) -> Icons.Default.PersonOutline
                label.contains("Proje", true) -> Icons.Default.FolderOpen
                label.contains("ülke", true) -> Icons.Default.Public
                label.contains("Kategori", true) -> Icons.Default.Category
                else -> Icons.Default.Tune
            }
            Icon(glyph, null, Modifier.size(19.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                if (value.isNotBlank() && value != label) Text(label, fontSize = 10.sp, lineHeight = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value.ifBlank { "$label seçin" }, style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (open) {
        var query by remember { mutableStateOf("") }
        AdmSheet(label, { open = false }, "${options.size} seçenek") {
            if (options.size > 7) AdmField("", query, { query = it }, icon = Icons.Default.Search, placeholder = "Ara…")
            val filtered = options.filter { it.contains(query, ignoreCase = true) }
            if (filtered.isEmpty()) AdmEmpty("Seçenek bulunamadı", if (options.isEmpty()) "Önce ilgili kayıtları ekleyin." else "Başka bir arama deneyin.", Icons.Default.Search)
            AdmCard(padding = 0.dp) {
                filtered.forEachIndexed { index, option ->
                    Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { onPick(option); open = false }
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(option, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            color = if (option == value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        if (option == value) Icon(Icons.Default.CheckCircle, "Seçili", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                    if (index < filtered.lastIndex) AdmDivider()
                }
            }
        }
    }
}

@Composable
fun AdmListRow(title: String, subtitle: String = "", icon: ImageVector, modifier: Modifier = Modifier,
               trailing: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AdmIcon(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing()
        if (onClick != null && trailing == null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun AdmDivider() { HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .65f)) }

@Composable
fun AdmEmpty(title: String, message: String, icon: ImageVector = Icons.Default.FolderOpen) {
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdmIcon(icon, size = 44.dp)
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
fun AdmPeriod(title: String, subtitle: String = "", onPrevious: () -> Unit, onNext: () -> Unit,
              onChoose: (() -> Unit)? = null) {
    // A week and a month use the same two-line geometry and fixed arrow slots.
    val periodHeight = (56f * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
    Surface(shape = RoundedCornerShape(13.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("adm-period")) {
        Row(Modifier.padding(horizontal = 3.dp).heightIn(min = periodHeight), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp).testTag("adm-period-previous")) {
                Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ChevronLeft, "Önceki dönem", tint = MaterialTheme.colorScheme.primary)
                }
            }
            Row(Modifier.weight(1f).testTag("adm-period-center")
                .then(if (onChoose != null) Modifier.clickable(onClick = onChoose) else Modifier)
                .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start) {
                Icon(Icons.Default.CalendarMonth, null, Modifier.size(21.dp).testTag("adm-period-icon"), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Both modes have a second line; even an empty subtitle reserves its baseline.
                    Text(subtitle.ifBlank { " " }, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            IconButton(onClick = onNext, modifier = Modifier.size(48.dp).testTag("adm-period-next")) {
                Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ChevronRight, "Sonraki dönem", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** Identical widths, heights, icon sizes and selected-state semantics in every overview. */
@Composable
internal fun AdmPeriodModeSwitch(monthly: Boolean, onWeekly: () -> Unit, onMonthly: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Weighted tracks can differ by one pixel on an odd-width screen.
        // Round both widths down in physical pixels; the remainder goes into
        // the center gap, not either button.
        val slotWidth = with(LocalDensity.current) {
            ((constraints.maxWidth - 10.dp.roundToPx()).coerceAtLeast(0) / 2).toDp()
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("adm-period-modes"),
            horizontalArrangement = Arrangement.SpaceBetween) {
            AdmAction("Haftalık", onWeekly, Modifier.width(slotWidth).fillMaxHeight()
                .testTag("adm-mode-week").semantics { selected = !monthly }, Icons.Default.DateRange, primary = !monthly)
            AdmAction("Aylık", onMonthly, Modifier.width(slotWidth).fillMaxHeight()
                .testTag("adm-mode-month").semantics { selected = monthly }, Icons.Default.CalendarMonth, primary = monthly)
        }
    }
}

@Composable
fun AdmWeekPicker(year: Int, week: Int, onChange: (Int, Int) -> Unit) {
    var choose by remember { mutableStateOf(false) }
    val monday = mondayOf(year, week)
    val formatter = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("tr-TR"))
    fun shift(delta: Long) {
        val next = monday.plusWeeks(delta)
        onChange(next.get(IsoFields.WEEK_BASED_YEAR), next.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
    }
    AdmPeriod("$year · Hafta $week", "${monday.format(formatter)} – ${monday.plusDays(6).format(formatter)}",
        { shift(-1) }, { shift(1) }, { choose = true })
    if (choose) {
        var selectedYear by remember { mutableStateOf(year) }
        var selectedWeek by remember { mutableStateOf(week) }
        AdmSheet("Hafta seçin", { choose = false }) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Picker("Yıl", selectedYear.toString(), ((year - 5)..(year + 5)).map { it.toString() }, {
                    selectedYear = it.toInt()
                    selectedWeek = selectedWeek.coerceAtMost(LocalDate.of(selectedYear, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR))
                }, Modifier.weight(1f))
                Picker("Hafta", selectedWeek.toString(), (1..LocalDate.of(selectedYear, 12, 28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)).map { it.toString() },
                    { selectedWeek = it.toInt() }, Modifier.weight(1f))
            }
            AdmAction("Haftayı göster", { onChange(selectedYear, selectedWeek); choose = false }, Modifier.fillMaxWidth(), Icons.Default.CalendarMonth)
        }
    }
}

@Composable
fun AdmStat(label: String, value: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Surface(modifier, color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            AdmIcon(icon, size = 32.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun admChromeBrush(): Brush = Brush.linearGradient(listOf(
    lerp(MaterialTheme.colorScheme.inverseSurface, MaterialTheme.colorScheme.inverseOnSurface, .055f),
    MaterialTheme.colorScheme.inverseSurface
))

/** Both weekly overview pages reserve exactly the same band, including at larger text sizes. */
@Composable
fun AdmSummaryBand(modifier: Modifier = Modifier, expandToContent: Boolean = false, semanticsTag: String = "weekly-summary", content: @Composable BoxScope.() -> Unit) {
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val height = 92.dp * fontScale
    // Keep the existing one-row Werkbon/Home band identical. Multi-row team totals
    // need a minimum, not a fixed height, so larger font settings never hide costs.
    val sizing = if (expandToContent) Modifier.heightIn(min = height) else Modifier.height(height)
    Box(modifier.fillMaxWidth().then(sizing).testTag(semanticsTag)
        .clip(RoundedCornerShape(16.dp)).background(admChromeBrush()),
        contentAlignment = Alignment.Center, content = content)
}

@Composable
fun AdmHero(label: String, value: String, detail: String = "", icon: ImageVector = Icons.Default.Schedule, modifier: Modifier = Modifier) {
    val fontScale = LocalDensity.current.fontScale
    AdmSummaryBand(modifier) {
      BoxWithConstraints(Modifier.fillMaxWidth()) {
        val showDecoration = maxWidth >= 360.dp && fontScale <= 1.15f
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.inversePrimary)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .8f))
                Text(value, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.inverseOnSurface)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .8f))
            }
            if (showDecoration) Icon(Icons.Default.Engineering, null, Modifier.size(52.dp), tint = MaterialTheme.colorScheme.inversePrimary.copy(alpha = .28f))
        }
      }
    }
}

@Composable
fun AdmBarChart(labels: List<String>, values: List<Double>, unit: String = "sa") {
    // Match the approved HTML: four dashed hour guides, a rounded even step,
    // a zero baseline and the same seven equal-width day columns.
    val hours=labels.indices.map{values.getOrElse(it){0.0}.takeIf{v->v.isFinite()&&v>=0.0}?:0.0}
    val step=maxOf(2.0,kotlin.math.ceil((hours.maxOrNull()?:0.0)/6.0)*2.0)
    val maximum=step*3.0
    val scale=LocalDensity.current.fontScale.coerceAtLeast(1f)
    val plotHeight=99.dp
    val topInset=(20f*scale).dp
    val bottomInset=(8f*scale).dp
    val axisWidth=(30f*scale).dp
    val totalHeight=plotHeight+topInset+bottomInset
    val lineColor=MaterialTheme.colorScheme.outlineVariant
    val accent=MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth().testTag("adm-hour-chart"),verticalArrangement=Arrangement.spacedBy(3.dp)){
        Row(Modifier.fillMaxWidth().height(totalHeight)){
            Column(Modifier.width(axisWidth).fillMaxHeight().padding(top=topInset-8.dp,bottom=0.dp,end=5.dp).testTag("adm-chart-axis"),
                horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.SpaceBetween){
                (0..3).forEach{i->Text(hoursText(maximum-step*i),Modifier.testTag("adm-chart-tick-"+i),
                    color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelSmall,maxLines=1)}
            }
            Box(Modifier.weight(1f).fillMaxHeight()){
                Canvas(Modifier.matchParentSize().padding(top=topInset,bottom=bottomInset)){
                    (0..3).forEach{i->
                        val y=size.height*i/3f
                        drawLine(lineColor,androidx.compose.ui.geometry.Offset(0f,y),androidx.compose.ui.geometry.Offset(size.width,y),
                            strokeWidth=1.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(),4.dp.toPx())))
                    }
                }
                Row(Modifier.fillMaxSize().padding(bottom=bottomInset),horizontalArrangement=Arrangement.spacedBy(2.dp),verticalAlignment=Alignment.Bottom){
                    hours.forEachIndexed{i,value->
                        Column(Modifier.weight(1f).semantics{contentDescription=labels[i]+": "+hoursText(value)+" "+unit},
                            horizontalAlignment=Alignment.CenterHorizontally){
                            if(value>0.0)Text(hoursText(value),style=MaterialTheme.typography.labelSmall,maxLines=1,
                                overflow=TextOverflow.Clip,fontWeight=FontWeight.Bold)
                            Box(Modifier.fillMaxWidth(.62f).height((plotHeight.value*value/maximum).toFloat().dp.coerceAtLeast(1.dp))
                                .background(if(value>0.0)accent else lineColor,RoundedCornerShape(4.dp)))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth()){
            Spacer(Modifier.width(axisWidth))
            Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                labels.forEach{label->
                    Box(Modifier.weight(1f),contentAlignment=Alignment.Center){
                        Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1)
                    }
                }
            }
        }
    }
}

// Compatibility for PDF/legacy helper call sites, deliberately routed through shared primitives.
@Composable fun Title(text: String) = AdmSection(text)
@Composable fun Field(label: String, value: String, secret: Boolean = false, onValue: (String) -> Unit) =
    AdmField(label, value, onValue, secret = secret)
@Composable fun PremiumCard(content: @Composable ColumnScope.() -> Unit) = AdmCard(content = content)
@Composable fun RowScope.TableHeader(text: String, weight: Float) {
    Text(text, Modifier.weight(weight).padding(horizontal = 6.dp), color = MaterialTheme.colorScheme.inverseOnSurface,
        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
}
@Composable fun RowScope.TableCell(text: String, weight: Float, fontWeight: FontWeight = FontWeight.Normal, color: Color = Color.Unspecified) {
    Text(text, Modifier.weight(weight).padding(horizontal = 6.dp), style = MaterialTheme.typography.bodySmall,
        fontWeight = fontWeight, color = color, maxLines = 3, overflow = TextOverflow.Ellipsis)
}
