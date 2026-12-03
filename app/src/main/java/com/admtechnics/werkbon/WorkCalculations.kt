package com.admtechnics.werkbon

import java.util.Locale

fun money(value: Double): String = "€" + String.format(Locale.GERMANY, "%,.2f", value)
fun hoursText(value: Double): String = String.format(Locale.GERMANY, "%.2f", value).trimEnd('0').trimEnd(',')

/** Full labels are snapshots. A unique project code also resolves after a project rename. */
fun resolveProject(state: AppState, label: String): Project? {
    val normalized = label.trim()
    state.projects.singleOrNull { "${it.code} - ${it.name}".trim() == normalized }?.let { return it }
    val code = normalized.substringBefore(" - ").trim()
    if (code.isBlank()) return null
    return state.projects.singleOrNull { it.code.trim().equals(code, ignoreCase = true) }
}

fun customerForProject(state: AppState, label: String): Customer? {
    val project = resolveProject(state, label) ?: return null
    if (project.customerName.isBlank()) return null
    return state.customers.singleOrNull { it.name.trim().equals(project.customerName.trim(), ignoreCase = true) }
}

/** Match the established FVDL billing agreement used by invoices and proformas. */
fun billingRate(customer: Customer, year: Int): Double = when {
    customer.name.contains("FRIED VAN DE LAAR", ignoreCase = true) && year == 2026 -> 46.61
    customer.name.contains("FRIED VAN DE LAAR", ignoreCase = true) && year == 2027 -> 48.0
    else -> customer.rate
}

data class WorkEstimate(val amount: Double, val missingLabels: List<String>, val hours: Double)

fun estimateWork(state: AppState, entries: List<WorkEntry>, year: Int): WorkEstimate {
    val missing = mutableListOf<String>()
    val amount = entries.groupBy { it.project }.entries.sumOf { (label, rows) ->
        val customer = customerForProject(state, label)
        val rate = customer?.let { billingRate(it, year) }
        if (rate == null || !rate.isFinite() || rate < 0) { missing.add(label); 0.0 }
        else r2(rows.sumOf { it.hours() } * rate)
    }
    return WorkEstimate(r2(amount), missing, r2(entries.sumOf { it.hours() }))
}
