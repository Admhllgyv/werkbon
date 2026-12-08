package com.admtechnics.werkbon

import android.content.Context
import android.graphics.Paint
import java.time.LocalDate

/** New documents only. The existing original/cache/archive lookup remains unchanged. */
internal object AdmProformaPdf {
    fun pages(ctx: Context,state: AppState,projectLabel: String,year: Int,week: Int,
              totalHours: Double,rate: Double,totalLabor: Double,totalExpenses: Double,
              subtotal: Double,btwRate: Double,btwAmount: Double,grandTotal: Double,
              note: String, date: LocalDate = LocalDate.now()): AdmPdfPages {
        require(listOf(totalHours,rate,totalLabor,totalExpenses,subtotal,btwRate,btwAmount,grandTotal).all { it.isFinite() })
        val s=AdmPdfStyle(ctx,state,projectLabel,year,week,minimumProjectTop=215f)
        val plan=AdmPdfPages(s)
        try {
            val approval=customerRequiresProforma(state,projectLabel)
            val title=if(approval)"PROFORMA" else "WERKOVERZICHT"
            val subtitle=if(approval)"Ter goedkeuring · Geen factuur" else "Weekstaat · Geen factuur"
            val flow=AdmPdfFlow(plan,title,subtitle,if(approval)"Proforma" else "Werkoverzicht")
            val right=Paint.Align.RIGHT;val left=Paint.Align.LEFT
            flow.block(50f) { c,y ->
                s.label(c,"DOCUMENTDATUM",s.left,y+12f);s.text(c,date.format(pdfDate),s.left,y+27f,11f,true)
                s.label(c,"REFERENTIE",s.left+170f,y+12f)
                s.fit(c,s.reference,s.left+170f,y+27f,s.width-170f,11f,true)
            }
            if(note.isNotBlank()) {
                val lines=s.wrap(note.trim(),s.width-20f,9.3f)
                for((index,chunk) in lines.chunked(30).withIndex())flow.block(chunk.size*13f+17f) { c,y ->
                    s.label(c,"OPMERKING"+if(index>0)" (vervolg)" else "",s.left,y+9f)
                    chunk.forEachIndexed { i,line -> s.text(c,line,s.left,y+22f+i*13f,9.3f) }
                }
            }
            val table=AdmPdfTable(s,listOf(218f,98f,99f,s.width-415f),
                listOf("Omschrijving","Aantal","Eenheidsprijs","Bedrag"),listOf(left,right,right,right),25f,30f)
            flow.table("01","Overzicht uitgevoerde werken","EUR",table,listOf(
                listOf("Gepresteerde uren",pdfHours(totalHours)+" uur",pdfEuro(rate),pdfEuro(totalLabor)),
                listOf("Kosten","1",pdfEuro(totalExpenses),pdfEuro(totalExpenses))))
            flow.block(124f) { c,top ->
                val y=top+12f;val x=s.left+233f;val w=s.width-233f
                s.label(c,"WEEKSTAAT",s.left,y+14f)
                s.fit(c,pdfHours(totalHours)+" uur",s.left,y+38f,210f,21f,true)
                s.text(c,"Bijbehorende werkbon en kosten",s.left,y+55f,9.3f,color=s.muted)
                s.text(c,"in de afzonderlijke PDF-bijlage.",s.left,y+68f,9.3f,color=s.muted)
                s.text(c,"Subtotaal",x,y+11f,10f);s.money(c,subtotal,s.right,y+11f,w-125f,10.5f)
                s.rule(c,x,y+20f,s.right)
                val vatLabel=if(btwRate==0.0)"BTW verlegd 0 %" else "BTW "+pdfHours(btwRate).trimEnd('0').trimEnd(',')+" %"
                s.fit(c,vatLabel,x,y+36f,w-125f,10f)
                s.money(c,btwAmount,s.right,y+36f,w-125f,10.5f)
                s.rect(c,x,y+49f,w,56f,s.navy);s.rect(c,x,y+49f,3f,56f,s.orange)
                s.label(c,"TOTAAL",x+13f,y+70f,s.white)
                s.money(c,grandTotal,s.right-13f,y+90f,w-26f,22f,s.white)
            }
            if(approval) {
                // Preserve FVDL's existing instructions; the customer policy determines approval, never its name.
                val instructions=listOf(
                    "Manurenlijst toevoegen als PDF toevoegen in mail",
                    "Eventuele bonnen van parkeerkosten toevoegen in mail",
                    "Factuur Hotelovernachtingen toevoegen in mail",
                    "Eventuele werkbon indien deze is verstrekt door de opdrachtgever (betreft geen urenstaat of weekstaat)",
                    "Materialen middels een apart PDF af leveren."
                )
                val items=instructions.map { s.wrap(it,s.width-18f,9.3f) }
                flow.block(22f+items.sumOf{(it.size*13f+3f).toDouble()}.toFloat()) { c,y ->
                    s.section(c,"02","Bijlagen en aanleverinstructies",y)
                    var base=y+23f
                    for(lines in items) {
                        s.rect(c,s.left+1f,base-5f,3.8f,3.8f,s.orange)
                        for(line in lines){s.text(c,line,s.left+13f,base,9.3f);base+=13f}
                        base+=3f
                    }
                }
            }
            return plan
        }catch(e:Throwable){plan.close();throw e}
    }
}
