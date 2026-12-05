package com.admtechnics.werkbon

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.admtechnics.werkbon.ui.theme.*
import java.util.Locale

private enum class ThemePart(val title: String, val detail: String) {
    ACCENT("Vurgu rengi", "Düğmeler, simgeler, grafikler ve seçimler"),
    CHROME("Başlık ve alt menü", "Üst başlık, gezinme çubuğu ve toplam kartları"),
    BACKGROUND("Sayfa zemini", "Ekranların ve açılan panellerin arka planı"),
    SURFACE("Kartlar ve alanlar", "Kartlar, listeler ve bilgi alanları"),
    TEXT("Yazılar", "Ana metinler; yardımcı yazılar aynı renkten türetilir"),
    BORDER("Çizgiler", "Kart kenarları, ayırıcılar ve alan çerçeveleri"),
    CHROME_TEXT("Başlık ve menü yazıları", "Başlıklar ve seçili olmayan menü simgeleri")
}

private fun ThemePalette.color(part: ThemePart): Color = when (part) {
    ThemePart.ACCENT -> accent
    ThemePart.CHROME -> chrome
    ThemePart.BACKGROUND -> background
    ThemePart.SURFACE -> surface
    ThemePart.TEXT -> text
    ThemePart.BORDER -> border
    ThemePart.CHROME_TEXT -> chromeText
}

private fun AppState.withColor(part: ThemePart, hex: String): AppState = when (part) {
    ThemePart.ACCENT -> copy(themeAccentHex = hex)
    ThemePart.CHROME -> copy(themeChromeHex = hex)
    ThemePart.BACKGROUND -> copy(themeBackgroundHex = hex)
    ThemePart.SURFACE -> copy(themeSurfaceHex = hex)
    ThemePart.TEXT -> copy(themeTextHex = hex)
    ThemePart.BORDER -> copy(themeBorderHex = hex)
    ThemePart.CHROME_TEXT -> copy(themeChromeTextHex = hex)
}

@Composable
fun ThemeSettings(state: AppState, onChange: (AppState) -> Unit) {
    var editing by remember { mutableStateOf<ThemePart?>(null) }
    val palette = themePalette(state)
    AdmCard {
        AdmSection("Renk paletiniz", Icons.Default.Palette)
        Text("Hazır bir vurgu rengi seçin veya her alanın rengini ayrı düzenleyin. Değişiklikler bütün sayfalarda uygulanır.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ThemePresets(if (state.themeAccentHex.isBlank()) state.themeName else "") {
            onChange(state.copy(themeName = it, themeAccentHex = ""))
        }
    }
    AdmHero("Tasarım önizlemesi", "ADM TECHNICS", "Başlık ve menü renginiz", Icons.Default.Palette)
    AdmCard(padding = 0.dp) {
        ThemePart.entries.forEachIndexed { index, part ->
            if (index > 0) AdmDivider()
            AdmListRow(part.title, part.detail, Icons.Default.Palette, onClick = { editing = part }, trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Surface(Modifier.size(28.dp), shape = CircleShape, color = palette.color(part),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {}
                    Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            })
        }
    }
    AdmCard {
        AdmSection("Önizleme", Icons.Default.Visibility)
        Text("Kart yazıları ve düğmeler seçtiğiniz paleti kullanır.", style = MaterialTheme.typography.bodyMedium)
        AdmAction("Örnek düğme", {}, icon = Icons.Default.Check)
    }
    AdmAction("Özgün turuncu / lacivert temaya dön", {
        onChange(state.copy(themeName = "orange", themeAccentHex = "", themeChromeHex = "", themeBackgroundHex = "",
            themeSurfaceHex = "", themeTextHex = "", themeBorderHex = "", themeChromeTextHex = ""))
    }, icon = Icons.Default.RestartAlt, primary = false)
    editing?.let { part ->
        ThemeColorEditor(part.title, palette.color(part), { editing = null }, onApply = {
            onChange(state.withColor(part, it)); editing = null
        }, onReset = { onChange(state.withColor(part, "")); editing = null })
    }
}

@Composable
private fun ThemePresets(selected: String, onSelect: (String) -> Unit) {
    val colors = listOf("orange" to ThemeOrange, "blue" to ThemeBlue, "green" to ThemeGreen,
        "red" to ThemeRed, "purple" to ThemePurple, "dark" to ThemeDarkGray)
    val names = listOf("Turuncu", "Mavi", "Yeşil", "Kırmızı", "Mor", "Gri")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        colors.forEachIndexed { index, (name, color) ->
            Surface(modifier = Modifier.size(46.dp).semantics {
                contentDescription = names[index]
                this.selected = selected == name
            }.clickable(role = Role.RadioButton) { onSelect(name) }, shape = CircleShape,
                color = Color.Transparent, contentColor = readableOn(color)) {
                Box(contentAlignment = Alignment.Center) {
                    Box(Modifier.size(29.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                        if (selected == name) Icon(Icons.Default.Check, null, Modifier.size(19.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeColorEditor(title: String, initial: Color, onDismiss: () -> Unit,
                             onApply: (String) -> Unit, onReset: () -> Unit) {
    var hex by remember(initial) { mutableStateOf(initial.hex()) }
    val valid = hex.removePrefix("#").matches(Regex("[0-9A-Fa-f]{6}"))
    val selected = parseThemeColor(hex, initial)
    val swatches = listOf("#071E30", "#173D35", "#42283B", "#485B70", "#EE6507", "#1278BF", "#228B65", "#8351BB",
        "#F4F7FB", "#FFF7EE", "#FFFFFF", "#152A3D", "#D8E1EA", "#B3C4D3", "#E9EFF5", "#232A34")
    AdmSheet(title, onDismiss, "Hazır renk veya özel renk kodu") {
        Surface(Modifier.fillMaxWidth().height(80.dp), shape = RoundedCornerShape(16.dp),
            color = selected, contentColor = readableOn(selected), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Box(contentAlignment = Alignment.Center) { Text(selected.hex(), style = MaterialTheme.typography.titleLarge) }
        }
        swatches.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { colorHex ->
                    val color = parseThemeColor(colorHex, Color.White)
                    Surface(onClick = { hex = colorHex }, modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(11.dp), color = color, contentColor = readableOn(color),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Box(contentAlignment = Alignment.Center) {
                            if (valid && selected == color) Icon(Icons.Default.Check, "$colorHex · seçili", Modifier.size(20.dp))
                            else Text(colorHex.takeLast(6), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        AdmField("Renk kodu", hex, { hex = it.trim().take(7).uppercase(Locale.ROOT) },
            icon = Icons.Default.Tag, keyboardType = KeyboardType.Ascii, placeholder = "#071E30")
        if (!valid) Text("# işaretinden sonra 6 haneli renk kodu girin.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        AdmAction("Rengi uygula", { onApply(selected.hex()) }, icon = Icons.Default.Check, enabled = valid)
        TextButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) { Text("Bu alanı varsayılana döndür") }
    }
}
