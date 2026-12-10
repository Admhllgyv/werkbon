package com.admtechnics.werkbon

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** Independent local OCR passes are evidence, not votes that can override a safety guard. */
internal object ReceiptOcrEvidence {
    const val MAX_READINGS = 6
    const val MAX_TEXT = 60_000

    private fun partialBank(text:String):Boolean {
        val flat=text.uppercase(Locale.ROOT).replace(Regex("\\s+")," ")
        return listOf("BEDRAG SPLITSEN","DETAILS VAN DE VERRICHTING","IK HERKEN DEZE VERRICHTING NIET")
            .any { flat.contains(it) }
    }

    fun resolve(texts:List<String>):ReceiptFields {
        val raw=texts.map{it.take(MAX_TEXT)}.filter{it.isNotBlank()}.distinct().take(MAX_READINGS)
        if(raw.isEmpty())return ReceiptFieldsParser.parse("")
        val parsed=raw.map(ReceiptFieldsParser::parse)
        val bank=parsed.filter{it.bankTransaction}
        val relevant=bank.ifEmpty{parsed}
        val best=relevant.maxByOrNull{
            (if(it.bankPurchaseDateExplicit)8 else 0)+(if(it.amount!=null&&!it.usedUnlabelledAmount)4 else 0)+
                (if(it.receiptDate!=null&&!it.dateAmbiguous)2 else 0)+(if(it.amount!=null)1 else 0)
        }!!
        val alternatives=raw.filter{it!=best.rawText}
        // A partially recognized bank screen must not turn into a generic expense suggestion.
        if(bank.isEmpty()&&raw.any(::partialBank)){
            return best.copy(amount=null,receiptDate=null,bankTransaction=true,
                bankPurchaseDateUnverified=true,alternativeTexts=alternatives)
        }
        val currencyList=parsed.mapNotNull{it.currency}.distinct()
        val currency=if(currencyList.size>1)"MIXED" else currencyList.singleOrNull()
        val credit=relevant.any{it.creditOrRefund}
        val incoming=relevant.any{it.bankIncoming}
        val blocked=relevant.any{it.bankExpenseBlocked}
        val pending=relevant.any{it.bankPending}
        val values=relevant.mapNotNull{it.amount?.takeIf{v->v.isFinite()&&v>=0}?.let{v->(v*100).roundToLong()}}.distinct()
        val ambiguousAmount=relevant.any{it.amountAmbiguous}||values.size>1
        val amount=values.singleOrNull()?.takeUnless{ambiguousAmount||credit||incoming||blocked||
            currency!=null&&currency!="EUR"}?.let{it/100.0}
        val weak=amount!=null&&relevant.filter{it.amount!=null}.all{it.usedUnlabelledAmount}

        // An explicitly recognized purchase date outranks the same screen's
        // posting date, but never a different purchase date or an ambiguous reading.
        val explicit=relevant.filter{it.bankPurchaseDateExplicit&&it.receiptDate!=null&&!it.dateAmbiguous}
        val explicitDates=explicit.mapNotNull{it.receiptDate}.distinct()
        val bookingDates=explicit.mapNotNull{it.bankBookingDate?:it.receiptDate}.distinct()
        val allDates=relevant.mapNotNull{it.receiptDate}.distinct()
        val dateConflict=if(explicit.isNotEmpty()){
            explicitDates.size!=1||bookingDates.size!=1||
                allDates.any{it !in explicitDates&&it !in bookingDates}
        }else allDates.size>1
        val ambiguousDate=relevant.any{it.dateAmbiguous}||dateConflict
        val date=if(ambiguousDate)null else if(explicit.isNotEmpty())explicitDates.singleOrNull() else allDates.singleOrNull()
        val confirmed=explicit.isNotEmpty()&&date!=null
        val booking=if(confirmed)bookingDates.singleOrNull()?.takeUnless{it==date} else null
        return best.copy(amount=amount,receiptDate=date,amountAmbiguous=ambiguousAmount,dateAmbiguous=ambiguousDate,
            currency=currency,usedUnlabelledAmount=weak,creditOrRefund=credit,bankTransaction=bank.isNotEmpty(),
            bankPending=pending,bankIncoming=incoming,bankBookingDate=booking,bankPurchaseDateExplicit=confirmed,
            bankPurchaseDateUnverified=!confirmed&&relevant.any{it.bankPurchaseDateUnverified},
            bankExpenseBlocked=blocked,alternativeTexts=alternatives)
    }

    fun needsMore(fields:ReceiptFields):Boolean =
        fields.amount==null||fields.receiptDate==null||fields.amountAmbiguous||fields.dateAmbiguous||
            fields.usedUnlabelledAmount||fields.bankPurchaseDateUnverified

    // ML Kit may split the left label and right value into different blocks.
    // Reconstruct only text on the same baseline; preserve all digits and words.
    data class Line(val text:String,val left:Int,val top:Int,val right:Int,val bottom:Int){
        val height:Int get()=bottom-top
        val center:Double get()=(top.toDouble()+bottom)/2
    }
    fun spatialText(lines:List<Line>):String {
        if(lines.isEmpty()||lines.any{it.height<=0||it.right<=it.left})return ""
        val rows=mutableListOf<MutableList<Line>>()
        for(line in lines.sortedWith(compareBy<Line>{it.center}.thenBy{it.left})){
            val last=rows.lastOrNull()
            val anchor=last?.firstOrNull()
            if(anchor!=null&&abs(anchor.center-line.center)<=minOf(anchor.height,line.height)/3.0&&
                last.none{it.left<line.right&&line.left<it.right})last.add(line)
            else rows.add(mutableListOf(line))
        }
        return rows.joinToString("\n"){row->row.sortedBy{it.left}.joinToString(" "){it.text}}
    }
}
