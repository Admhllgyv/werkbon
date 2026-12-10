package com.admtechnics.werkbon

import java.util.Locale
import java.text.Collator

fun money(value: Double): String = "€" + String.format(Locale.GERMANY, "%,.2f", value)
fun hoursText(value: Double): String = String.format(Locale.GERMANY, "%.2f", value).trimEnd('0').trimEnd(',')

internal fun Project.identity()=ProjectIdentity(code,name,customerName)
internal fun Project.identities()=listOf(identity())+previous
internal fun ProjectIdentity.label()="$code - $name"

internal fun AppState.projectsForCode(code:String):List<Project> = projects.filter { p ->
    p.identities().any { it.code.trim().equals(code.trim(),true) }
}

/** Full recorded labels disambiguate legacy reused codes. A bare code is usable only with one owner. */
fun resolveProject(state: AppState, label: String): Project? {
    val normalized = label.trim()
    if(normalized.isEmpty())return null
    val exact=state.projects.filter{p->p.identities().any{it.label().trim().equals(normalized,true)}}
    if(exact.isNotEmpty())return exact.singleOrNull()
    return state.projectsForCode(normalized.substringBefore(" - ")).singleOrNull()
}

internal fun editProject(state:AppState,original:Project,edited:Project):Project {
    require(state.projects.count{it==original}==1){"Birden fazla aynı proje kaydı var."}
    val changed=edited.identity()!=original.identity()
    if(!changed)return edited
    require(state.projectsForCode(edited.code).none{it!=original}){
        "Bu proje kodu başka bir projeye veya geçmiş kaydına bağlı. Benzersiz bir kod girin."
    }
    return edited.copy(previous=(original.previous+original.identity()).distinct().filterNot{it==edited.identity()})
}

fun customerForProject(state: AppState, label: String): Customer? {
    val project = resolveProject(state, label) ?: return null
    if (project.customerName.isBlank()) return null
    return state.customers.singleOrNull { it.name.trim().equals(project.customerName.trim(), ignoreCase = true) }
}

/** Approval remains required when an old or ambiguous project has no unique customer. */
fun customerRequiresProforma(state: AppState, label: String): Boolean =
    customerForProject(state, label)?.proformaRequired ?: true

/** The work site's city is explicit; a customer's registered address is not a work site. */
fun projectCity(project: Project): String = project.city.trim().ifBlank { project.name.trim() }

fun orderedProjectLabels(state: AppState, labels: List<String>): List<String> {
    val collator = Collator.getInstance(Locale.forLanguageTag("tr-TR")).apply { strength = Collator.PRIMARY }
    return labels.sortedWith { left, right ->
        val a = resolveProject(state, left)
        val b = resolveProject(state, right)
        val cityOrder = collator.compare(a?.let(::projectCity) ?: left.substringAfter(" - "), b?.let(::projectCity) ?: right.substringAfter(" - "))
        if (cityOrder != 0) cityOrder else collator.compare(a?.name ?: left, b?.name ?: right).let {
            if (it != 0) it else collator.compare(a?.code ?: left, b?.code ?: right)
        }
    }
}

/** The work/ISO-week year, not the current calendar year, selects the customer's agreement.
 * Saved proforma items and sent invoice totals remain independent snapshots. */
fun billingRate(customer: Customer, year: Int): Double =
    validatedCustomerAgreements(customer.agreements).singleOrNull { it.year == year }?.hourlyRate ?: customer.rate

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
