package com.admtechnics.werkbon

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Single generation route for current weeks and project history. Originals are opened separately. */
internal object WerkbonDocumentGeneration {
    suspend fun create(ctx:Context,label:String,selectedYear:Int,selectedWeek:Int,expectedProjectCode:String?=null):Pair<File,String?> =
        withContext(Dispatchers.IO) {
        val selectedKey="$selectedYear-W$selectedWeek"
        val (allWeeks,allExpenses,currentState)=DataFiles.withLock {
            TeamCorrectionSync.requireWerkbonReadable(ctx,selectedKey,label)
            Triple(WeekStore.load(ctx),ExpenseStore.load(ctx),Store.load(ctx))
        }
        fun matches(project:String)=WeeklyFinance.projectLabel(currentState,project)==label
        val snapshot=allWeeks[selectedKey].orEmpty()
        val expenseSnapshot=allExpenses[selectedKey].orEmpty()
        val projectCode=resolveProject(currentState,label)?.code ?: label.substringBefore(" - ").trim()
        require(projectCode.isNotBlank()&&label.isNotBlank()) { "Proje bilgisi eksik." }
        if(expectedProjectCode!=null)check(projectCode.equals(expectedProjectCode,true)) { "Proje bilgisi değişti; tekrar seçin." }
        val customer=customerForProject(currentState,label)
        val requiresSignature=customer?.workflow?.signatureRequired==true
        val session=if(requiresSignature)TeamCredentials.load(ctx) else null
        val bundle=if(requiresSignature&&session!=null) {
            TeamPdfSignatures.load(ctx,currentState,session,label,allWeeks,selectedYear,selectedWeek)
        } else TeamPdfSignatures.Bundle(emptyList(),0)
        val signatures=bundle.signatures
        val coverage=if(requiresSignature)TeamSignatureCoverage.coverage(snapshot.filter { matches(it.project) },mondayOf(selectedYear,selectedWeek),signatures) else null
        val record = DataFiles.withLock {
            TeamCorrectionSync.requireWerkbonReadable(ctx,selectedKey,label)
            val latestWeeks=WeekStore.load(ctx)
            val latest=latestWeeks[selectedKey].orEmpty()
            (latest.map{it.project}+expenseSnapshot.map{it.project}).distinct().filter(::matches).forEach {
                TeamCorrectionSync.requireWerkbonReadable(ctx,selectedKey,it)
            }
            check(latest==snapshot&&ExpenseStore.load(ctx)[selectedKey].orEmpty()==expenseSnapshot&&
                Store.load(ctx)==currentState&&(!requiresSignature||latestWeeks==allWeeks)) {
                "Saatler veya proje bilgileri değişti; PDF'yi yeniden oluşturun."
            }
            val generated = PdfMaker.makePdf(ctx, currentState, label,
                latest.filter{matches(it.project)}.map{it.copy(project=label)},
                expenseSnapshot.filter{matches(it.project)}.map{it.copy(project=label)}, selectedYear, selectedWeek,
                File(ctx.cacheDir, "werkbon_generation"), signatures,bundle.excluded).file
            try {
                DocumentStore.record(ctx, DocumentType.WERKBON,
                    projectCode,
                    label, selectedYear, selectedWeek, generated)
            } finally { generated.delete() }
        }
        val summary=coverage?.let {
            val status=when {
                it.totalMinutes<=0||it.signedMinutes==0 -> "Gerekli imza eksik veya doğrulanamadı."
                it.signedMinutes<it.totalMinutes -> "Belge kısmi imzalı."
                bundle.excluded>0 -> "Bazı imzalar doğrulanamadı."
                else -> "Müşteri imzaları doğrulandı."
            }
            status+" · "+it.signedMinutes/60+" sa "+it.signedMinutes%60+" dk / "+it.totalMinutes/60+" sa "+it.totalMinutes%60+" dk"+
                (if(bundle.excluded>0) " · "+bundle.excluded+" imza eklenmedi." else "")
        } ?: if(customer==null) "Müşteri eşleşmesi yok; imza tercihi doğrulanamadı." else null
        (DocumentStore.file(ctx, record) ?: error("Oluşturulan PDF arşivde bulunamadı.")) to summary
        }
}
