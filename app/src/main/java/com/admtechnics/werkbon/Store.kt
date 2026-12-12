package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Worker(val name: String, val rate: Double, val payTerms: List<WorkerPayTerm> = emptyList(), val profile: WorkerProfile = WorkerProfile(), val payRevisions: List<WorkerPayRevision> = emptyList())
// MÜŞTERİ SINIFI GÜNCELLENDİ (Adres parçaları eklendi)
data class Customer(
    val name: String, 
    val street: String = "", 
    val houseNumber: String = "", 
    val zipCode: String = "", 
    val city: String = "", 
    val country: String = "BE",
    val btw: String, 
    val rate: Double = 46.61,
    val proformaRequired: Boolean = true,
    val agreements: List<CustomerAgreement> = legacyCustomerAgreements(name),
    val workflow: CustomerWorkflow = CustomerWorkflow(),
    val archived:Boolean = false
)
data class ProjectIdentity(val code: String, val name: String, val customerName: String)
data class Project(val code: String, val name: String, val customerName: String = "", val city: String = "",
    val archived: Boolean = false, val createdAt: Long = 0L, val previous: List<ProjectIdentity> = emptyList())
data class ProformaItem(val description: String, val quantity: Double, val price: Double)
data class Proforma(val id: String, val projectName: String, val date: String, val items: List<ProformaItem>, val note: String = "", val year: Int = 0, val week: Int = 0, val subtotal: Double = 0.0, val reference: String = "", val invoiceNumber: String = "", val approvalRequired: Boolean? = null, val customerVat: String = "", val testArchived: Boolean = false, val vatRate: Double? = null, val pdfId: String = "", val exported: Boolean = false, val autoSource: String = "", val autoFingerprint: String = "")

data class InvoiceDraftOrigin(
    val key:String,val fingerprint:String,val customerVat:String,val subtotal:Double,val approvalHash:String=""
){
    init{
        require(key.matches(Regex("[a-f0-9]{64}"))&&fingerprint.matches(Regex("[a-f0-9]{64}")))
        require(customerVat.isNotBlank()&&subtotal.isFinite()&&subtotal>0)
        require(approvalHash.isBlank()||approvalHash.matches(Regex("[a-f0-9]{64}")))
    }
    internal fun json()=JSONObject().put("key",key).put("fingerprint",fingerprint)
        .put("customerVat",customerVat).put("subtotal",subtotal).put("approvalHash",approvalHash)
    companion object{
        internal fun parse(o:JSONObject)=InvoiceDraftOrigin(o.getString("key"),o.getString("fingerprint"),
            o.getString("customerVat"),o.getDouble("subtotal"),o.optString("approvalHash"))
    }
}

data class InvoiceDraft(
    val id: String,
    val project: String,
    val year: Int,
    val week: Int,
    val reference: String,
    val description: String,
    val manualAmount: String?,
    val vatRate: Double,
    val reverseCharge: Boolean,
    val origin: InvoiceDraftOrigin? = null,
    val vatConfirmed: Boolean = false
)

data class SentInvoice(
    val invoiceNumber: String,
    val date: String,
    val customerName: String,
    val projectName: String,
    val amount: Double,
    val reference: String = "",
    val workYear: Int = 0,
    val workWeek: Int = 0,
    val workProjectCode: String = "",
    val workCustomerVat: String = "",
    val environment: InvoiceEnvironment = InvoiceEnvironment.UNKNOWN,
    val testArchived: Boolean = false,
    val billitOrderId: Long = 0,
    val billitExternalKey: String = "",
    val workSubtotal: Double? = null,
    val sandboxReplacement:Boolean = false,
    val localHidden:Boolean = false,
    val localNote:String = ""
)

data class AppState(
    val compName: String,
    val compStreet: String, // Firma Sokak
    val compHouseNumber: String, // Firma Kapı No
    val compZipCode: String, // Firma Posta Kodu
    val compCity: String, // Firma Şehir
    val compCountry: String, // Firma Ülke
    val compEmail: String,
    val compGsm: String,
    val compBtw: String,
    val compIban: String, // YENİ
    val compBic: String, // YENİ
    val compLogoPath: String,
    val workers: List<Worker>,
    val projects: List<Project>,
    val categories: List<String>,
    val proformas: List<Proforma> = emptyList(),
    val customers: List<Customer> = emptyList(),
    val themeName: String = "blue",
    val billitApiKey: String = "",
    val billitPartyId: String = "",
    val sentInvoices: List<SentInvoice> = emptyList(),
    val themeAccentHex: String = "",
    val themeChromeHex: String = "",
    val themeBackgroundHex: String = "",
    val themeSurfaceHex: String = "",
    val themeTextHex: String = "",
    val themeBorderHex: String = "",
    val themeChromeTextHex: String = "",
    val invoiceDrafts: List<InvoiceDraft> = emptyList(),
    val suppressedProformas: List<String> = emptyList(),
    val suppressedInvoiceDrafts: List<String> = emptyList(),
    val bestellingDecisions: Map<String, BestellingDecision> = emptyMap(),
    val releasedSandboxInvoices:Set<String> = emptySet(),
    val clearedSandboxInvoices:Set<String> = emptySet(),
    val clearedLegacyTestInvoices:Set<String> = emptySet(),
    val supersededProformaIds:Set<String> = emptySet()
)

object Store {
    private const val FILE_NAME = "werkbon_data.json"

    fun defaults() = AppState(
        compName = "ADM TECHNICS",
        compStreet = "Scheepvaartstraat",
        compHouseNumber = "5",
        compZipCode = "3590",
        compCity = "Diepenbeek",
        compCountry = "BE",
        compEmail = "admtechnics2018@gmail.com",
        compGsm = "0467752557",
        compBtw = "0707743276",
        compIban = "BE9868932157293",
        compBic = "GKCCBEBB",
        compLogoPath = "",
        workers = emptyList(),
        projects = emptyList(),
        categories = listOf("Malzeme", "Parking", "Eten", "Hotel"),
        proformas = emptyList(),
        customers = emptyList(),
        themeName = "orange",
        sentInvoices = emptyList()
    )

    fun load(ctx: Context): AppState {
        val text = DataFiles.readText(ctx, FILE_NAME) ?: return defaults()
        return parse(JSONObject(text))
    }

    fun save(ctx: Context, s: AppState) {
        DataFiles.writeText(ctx, FILE_NAME, toJson(s).toString())
    }

    private fun toJson(s: AppState): JSONObject {
        val o = JSONObject()
        o.put("compName", s.compName)
        o.put("compStreet", s.compStreet)
        o.put("compHouseNumber", s.compHouseNumber)
        o.put("compZipCode", s.compZipCode)
        o.put("compCity", s.compCity)
        o.put("compCountry", s.compCountry)
        o.put("compEmail", s.compEmail)
        o.put("compGsm", s.compGsm)
        o.put("compBtw", s.compBtw)
        o.put("compIban", s.compIban)
        o.put("compBic", s.compBic)
        o.put("compLogoPath", s.compLogoPath)
        o.put("themeName", s.themeName)
        o.put("themeAccentHex", s.themeAccentHex)
        o.put("themeChromeHex", s.themeChromeHex)
        o.put("themeBackgroundHex", s.themeBackgroundHex)
        o.put("themeSurfaceHex", s.themeSurfaceHex)
        o.put("themeTextHex", s.themeTextHex)
        o.put("themeBorderHex", s.themeBorderHex)
        o.put("themeChromeTextHex", s.themeChromeTextHex)
        o.put("billitApiKey", s.billitApiKey)
        o.put("billitPartyId", s.billitPartyId)
        
        val wa = JSONArray()
        for (w in s.workers) wa.put(JSONObject().put("name", w.name).put("rate", w.rate).put("payTerms",WorkerPay.encode(w)).put("profile",w.profile.json()).put("payRevisions",WorkerPay.encodeRevisions(w)))
        o.put("workers", wa)
        
        val pa = JSONArray()
        for (p in s.projects) pa.put(JSONObject().put("code", p.code).put("name", p.name).put("customerName", p.customerName).put("city", p.city).put("archived",p.archived).put("createdAt",p.createdAt).apply {
            if(p.previous.isNotEmpty())put("previous",JSONArray(p.previous.map{ prior ->
                JSONObject().put("code",prior.code).put("name",prior.name).put("customerName",prior.customerName)
            }))
        })
        o.put("projects", pa)
        
        val ca = JSONArray()
        for (c in s.categories) ca.put(c)
        o.put("categories", ca)

        val cua = JSONArray()
        for (c in s.customers) {
            cua.put(JSONObject()
                .put("name", c.name)
                .put("street", c.street)
                .put("houseNumber", c.houseNumber)
                .put("zipCode", c.zipCode)
                .put("city", c.city)
                .put("country", c.country)
                .put("btw", c.btw)
                .put("rate", c.rate)
                .put("proformaRequired", c.proformaRequired)
                .put("agreements", customerAgreementsJson(c.agreements))
                .put("workflow", c.workflow.toJson())
                .put("archived",c.archived)
            )
        }
        o.put("customers", cua)

        val pra = JSONArray()
        for (pr in s.proformas) {
            val prObj = JSONObject().put("id", pr.id).put("projectName", pr.projectName).put("date", pr.date).put("note", pr.note).put("year", pr.year).put("week", pr.week).put("subtotal", pr.subtotal).put("reference", pr.reference).put("invoiceNumber", pr.invoiceNumber)
            prObj.put("testArchived", pr.testArchived)
            pr.vatRate?.let { prObj.put("vatRate", it) }
            if (pr.pdfId.isNotBlank()) prObj.put("pdfId", pr.pdfId)
            if (pr.exported) prObj.put("exported", true)
            if(pr.autoSource.isNotBlank())prObj.put("autoSource",pr.autoSource).put("autoFingerprint",pr.autoFingerprint)
            pr.approvalRequired?.let { prObj.put("approvalRequired", it) }
            if (pr.customerVat.isNotBlank()) prObj.put("customerVat", pr.customerVat)
            val ia = JSONArray()
            for (item in pr.items) ia.put(JSONObject().put("description", item.description).put("quantity", item.quantity).put("price", item.price))
            prObj.put("items", ia)
            pra.put(prObj)
        }
        o.put("proformas", pra)

        val sia = JSONArray()
        for (inv in s.sentInvoices) {
            sia.put(JSONObject().put("invoiceNumber", inv.invoiceNumber).put("date", inv.date).put("customerName", inv.customerName).put("projectName", inv.projectName).put("amount", inv.amount).put("reference", inv.reference).put("workYear", inv.workYear).put("workWeek", inv.workWeek).put("workProjectCode", inv.workProjectCode).put("workCustomerVat", inv.workCustomerVat).put("environment", inv.environment.name).put("testArchived", inv.testArchived).put("billitOrderId",inv.billitOrderId).put("billitExternalKey",inv.billitExternalKey).put("workSubtotal",inv.workSubtotal ?: JSONObject.NULL).put("sandboxReplacement",inv.sandboxReplacement).put("localHidden",inv.localHidden).put("localNote",inv.localNote))
        }
        o.put("sentInvoices", sia)
        val drafts = JSONArray()
        for (draft in s.invoiceDrafts) {
            drafts.put(JSONObject().put("id", draft.id).put("project", draft.project).put("vatConfirmed",draft.vatConfirmed)
                .put("year", draft.year).put("week", draft.week).put("reference", draft.reference)
                .put("description", draft.description).put("manualAmount", draft.manualAmount ?: JSONObject.NULL)
                .put("vatRate", draft.vatRate).put("reverseCharge", draft.reverseCharge)
                .apply { draft.origin?.let{put("origin",it.json())} })
        }
        o.put("invoiceDrafts", drafts)
        o.put("suppressedProformas",JSONArray(s.suppressedProformas))
        o.put("suppressedInvoiceDrafts",JSONArray(s.suppressedInvoiceDrafts))
        o.put("releasedSandboxInvoices",JSONArray(s.releasedSandboxInvoices.sorted()))
        o.put("clearedSandboxInvoices",JSONArray(s.clearedSandboxInvoices.sorted()))
        o.put("clearedLegacyTestInvoices",JSONArray(s.clearedLegacyTestInvoices.sorted()))
        o.put("supersededProformaIds",JSONArray(s.supersededProformaIds.sorted()))
        o.put("bestellingDecisions",JSONObject(s.bestellingDecisions.mapValues { (_,entry)->
            JSONObject().put("closed",entry.closed).put("note",entry.note)
        }))

        return o
    }

    private fun parse(o: JSONObject): AppState {
        val d = defaults()
        val workers = ArrayList<Worker>()
        val wa = o.array("workers", required = true)
        for (i in 0 until wa.length()) {
            val x = wa.getJSONObject(i)
            workers.add(Worker(x.getString("name"), x.number("rate", 20.0),WorkerPay.decode(x),WorkerProfile.parse(x.optJSONObject("profile")),WorkerPay.decodeRevisions(x)))
        }
        
        val projects = ArrayList<Project>()
        val pa = o.array("projects", required = true)
        for (i in 0 until pa.length()) {
            val x = pa.getJSONObject(i)
            projects.add(Project(x.getString("code"), x.getString("name"), x.optString("customerName", ""), x.optString("city", ""),if(x.has("archived"))x.getBoolean("archived") else false,x.optLong("createdAt",0L).also{require(it>=0)},
                x.array("previous").let { previous ->
                    (0 until previous.length()).map { index ->
                        val prior=previous.getJSONObject(index)
                        ProjectIdentity(prior.getString("code"),prior.getString("name"),prior.getString("customerName"))
                    }
                }))
        }
        
        val cats = ArrayList<String>()
        val ca = o.array("categories", required = true)
        for (i in 0 until ca.length()) cats.add(ca.getString(i))

        val customers = ArrayList<Customer>()
        val cua = o.array("customers")
        for (i in 0 until cua.length()) {
            val x = cua.getJSONObject(i)
            customers.add(Customer(
                name = x.getString("name"),
                street = x.optString("street", ""),
                houseNumber = x.optString("houseNumber", ""),
                zipCode = x.optString("zipCode", ""),
                city = x.optString("city", ""),
                country = if (x.optString("btw").filter { it.isLetterOrDigit() }.uppercase() == "NL857297582B02") "NL" else x.optString("country", "BE"),
                btw = x.getString("btw"),
                rate = x.number("rate", 46.61),
                proformaRequired = if (x.has("proformaRequired")) x.get("proformaRequired").let {
                    require(it is Boolean) { "Müşterinin proforma ayarı okunamadı." }; it
                } else true,
                agreements = if (x.has("agreements")) parseCustomerAgreements(x.getJSONArray("agreements"))
                    else legacyCustomerAgreements(x.getString("name")),
                workflow = if (x.has("workflow")) CustomerWorkflow.fromJson(x.getJSONObject("workflow")) else CustomerWorkflow(),
                archived=x.optBoolean("archived")
            ))
        }

        val proformas = ArrayList<Proforma>()
        val pra = o.array("proformas")
        for (i in 0 until pra.length()) {
            val pObj = pra.getJSONObject(i)
            val items = ArrayList<ProformaItem>()
            val ia = pObj.array("items", required = true)
            for (j in 0 until ia.length()) {
                val iObj = ia.getJSONObject(j)
                items.add(ProformaItem(iObj.getString("description"), iObj.number("quantity", 1.0), iObj.number("price", 0.0)))
            }
            val approvalRequired = if (!pObj.has("approvalRequired") || pObj.isNull("approvalRequired")) null
                else pObj.get("approvalRequired").let { require(it is Boolean) { "Belgenin onay ayarı okunamadı." }; it }
            proformas.add(Proforma(pObj.getString("id"), pObj.getString("projectName"), pObj.getString("date"), items, pObj.optString("note", ""), pObj.optInt("year"), pObj.optInt("week"), pObj.number("subtotal", 0.0), pObj.optString("reference"), pObj.optString("invoiceNumber"), approvalRequired, pObj.optString("customerVat", ""), pObj.archiveFlag(),
                pObj.number("vatRate", 0.0).takeIf { pObj.has("vatRate") },
                pObj.optString("pdfId", ""), pObj.optBoolean("exported"), pObj.optString("autoSource"),pObj.optString("autoFingerprint")))
            require(proformas.last().let{p->(p.autoSource.isBlank()&&p.autoFingerprint.isBlank())||
                (p.autoSource.matches(Regex("[a-f0-9]{64}"))&&p.autoFingerprint.matches(Regex("[a-f0-9]{64}")))}){"Otomatik belge kimliği okunamadı."}
        }

        val drafts = o.array("invoiceDrafts")
        val invoiceDrafts = (0 until drafts.length()).map { index ->
            val item = drafts.getJSONObject(index)
            InvoiceDraft(item.getString("id"), item.getString("project"), item.getInt("year"), item.getInt("week"),
                item.getString("reference"), item.getString("description"),
                if (item.isNull("manualAmount")) null else item.getString("manualAmount"),
                item.number("vatRate", 0.0), item.getBoolean("reverseCharge"),
                item.optJSONObject("origin")?.let{InvoiceDraftOrigin.parse(it)},item.optBoolean("vatConfirmed"))
        }
        require(invoiceDrafts.map { it.id }.distinct().size == invoiceDrafts.size) { "Fatura taslak kimliği tekrarlanıyor." }

        val sentInvoices = ArrayList<SentInvoice>()
        val sia = o.array("sentInvoices")
        for (i in 0 until sia.length()) {
            val x = sia.getJSONObject(i)
            sentInvoices.add(SentInvoice(x.getString("invoiceNumber"), x.getString("date"), x.getString("customerName"), x.getString("projectName"), x.number("amount", 0.0), x.optString("reference", ""), x.optInt("workYear"), x.optInt("workWeek"), x.optString("workProjectCode"), x.optString("workCustomerVat"),
                if (x.has("environment")) InvoiceEnvironment.valueOf(x.getString("environment")) else InvoiceEnvironment.UNKNOWN,
                x.archiveFlag(), x.optLong("billitOrderId",0), x.optString("billitExternalKey",""),
                x.optDouble("workSubtotal").takeIf{it.isFinite()&&it>0},x.optBoolean("sandboxReplacement"),x.optBoolean("localHidden"),x.optString("localNote")))
        }

        return AppState(
            compName = o.optString("compName", d.compName),
            compStreet = o.optString("compStreet", d.compStreet),
            compHouseNumber = o.optString("compHouseNumber", d.compHouseNumber),
            compZipCode = o.optString("compZipCode", d.compZipCode),
            compCity = o.optString("compCity", d.compCity),
            compCountry = o.optString("compCountry", d.compCountry),
            compEmail = o.optString("compEmail", d.compEmail),
            compGsm = o.optString("compGsm", d.compGsm),
            compBtw = o.optString("compBtw", d.compBtw),
            compIban = o.optString("compIban", d.compIban),
            compBic = o.optString("compBic", d.compBic),
            compLogoPath = o.optString("compLogoPath", ""),
            workers = workers,
            projects = projects,
            categories = cats,
            proformas = proformas,
            customers = customers,
            themeName = o.optString("themeName", "blue"),
            billitApiKey = o.optString("billitApiKey", ""),
            billitPartyId = o.optString("billitPartyId", ""),
            sentInvoices = sentInvoices,
            invoiceDrafts = invoiceDrafts,
            suppressedProformas = o.array("suppressedProformas").let{rows->
                (0 until rows.length()).map{rows.getString(it).also{key->require(key.matches(Regex("[a-f0-9]{64}")))}}.distinct()
            },
            suppressedInvoiceDrafts = o.array("suppressedInvoiceDrafts").let{rows->
                (0 until rows.length()).map{rows.getString(it).also{key->require(key.matches(Regex("[a-f0-9]{64}")))}}.distinct()
            },
            releasedSandboxInvoices=o.array("releasedSandboxInvoices").let{rows->
                ((0 until rows.length()).map{rows.getString(it)}+o.optString("releasedSandboxInvoice"))
                    .filter{it.isNotBlank()}.toSet()
            },
            clearedSandboxInvoices=o.array("clearedSandboxInvoices").let{rows->
                (0 until rows.length()).map{rows.getString(it)}.filter{it.isNotBlank()}.toSet()
            },
            clearedLegacyTestInvoices=o.array("clearedLegacyTestInvoices").let{rows->
                (0 until rows.length()).map{rows.getString(it)}.filter{it.isNotBlank()}.toSet()
            },
            supersededProformaIds=o.array("supersededProformaIds").let{rows->
                (0 until rows.length()).map{rows.getString(it)}.filter{it.isNotBlank()}.toSet()
            },
            bestellingDecisions = o.optJSONObject("bestellingDecisions")?.let{data->
                data.keys().asSequence().associateWith{key->
                    require(key.matches(Regex("[a-f0-9]{64}")))
                    val row=data.getJSONObject(key)
                    BestellingDecision(row.getBoolean("closed"),row.getString("note"))
                }
            }.orEmpty(),
            themeAccentHex = o.optString("themeAccentHex", ""),
            themeChromeHex = o.optString("themeChromeHex", ""),
            themeBackgroundHex = o.optString("themeBackgroundHex", ""),
            themeSurfaceHex = o.optString("themeSurfaceHex", ""),
            themeTextHex = o.optString("themeTextHex", ""),
            themeBorderHex = o.optString("themeBorderHex", ""),
            themeChromeTextHex = o.optString("themeChromeTextHex", "")
        )
    }

    private fun JSONObject.archiveFlag(): Boolean =
        if (!has("testArchived")) false else get("testArchived").let {
            require(it is Boolean) { "Test arşivi bilgisi okunamadı." }; it
        }

    private fun JSONObject.array(name: String, required: Boolean = false): JSONArray {
        if (!has(name) && !required) return JSONArray()
        return getJSONArray(name)
    }

    private fun JSONObject.number(name: String, fallback: Double): Double {
        val value = if (has(name)) getDouble(name) else fallback
        require(value.isFinite()) { "$name alanı geçerli bir sayı değil." }
        return value
    }
}

fun fmt(d: Double): String = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()
