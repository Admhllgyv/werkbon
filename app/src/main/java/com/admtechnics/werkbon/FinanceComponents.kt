package com.admtechnics.werkbon

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun FinanceSummary(hours: Double, rate: Double, expenses: Double) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = .55f), RoundedCornerShape(14.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AdmIcon(Icons.Default.Schedule)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Seçilen hafta özeti", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text("${hoursText(hours)} saat · ${money(rate)} / saat", style = MaterialTheme.typography.bodyMedium)
            Text("Fiş / gider: ${money(expenses)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun FinanceAmountRow(label: String, value: Double, icon: ImageVector? = null, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = if (strong) 6.dp else 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
        }
        Text(label, Modifier.weight(1f), fontSize = 12.sp, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(8.dp))
        Text(money(value), fontSize = if (strong) 18.sp else 13.sp, fontWeight = if (strong) FontWeight.Bold else FontWeight.Medium, color = if (strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun FinanceNotice(text: String, isError: Boolean = false) {
    val color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().background(color.copy(alpha = .07f), RoundedCornerShape(12.dp)).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (isError) Icons.Default.ErrorOutline else Icons.Default.Info, null, Modifier.size(18.dp), tint = color)
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (isError) color else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun FinanceStatus(label: String, completed: Boolean = false) {
    val color = if (completed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    Text(label, Modifier.background(color.copy(alpha = .10f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 3.dp), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = color)
}

internal fun financeNumber(value: String): Double? = value.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

@Composable
internal fun FinanceTrailing(amount: Double) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(money(amount), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
