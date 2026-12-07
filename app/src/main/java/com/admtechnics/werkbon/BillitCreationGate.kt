package com.admtechnics.werkbon

import java.time.LocalDate
import java.time.temporal.IsoFields

/** Explicit per-invoice production authorization, never a saved global "always send" setting. */
internal object BillitCreationGate {
    fun numberValid(number:String)=number.matches(Regex("[A-Za-z0-9_-]{1,120}"))
    fun validate(environment:InvoiceEnvironment,number:String,year:Int,week:Int,
        productionApproved:Boolean,partyId:String,approvedPartyId:String){
        require(numberValid(number)){"Fatura numarası geçersiz."}
        require(year in 2000..2100&&week in 1..LocalDate.of(year,12,28).get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)){"Çalışma yılı veya haftası geçersiz."}
        require(partyId.matches(Regex("[1-9][0-9]{0,9}"))&&partyId.toLong()<=Int.MAX_VALUE){"Billit Party ID geçersiz."}
        when(environment){
            InvoiceEnvironment.SANDBOX->require(!productionApproved&&approvedPartyId.isBlank()){"Test ve canlı onay karıştı."}
            InvoiceEnvironment.PRODUCTION->require(productionApproved&&approvedPartyId==partyId){"Bu canlı firma ve fatura için açık onay gerekli."}
            else->error("Billit ortamı doğrulanamadı.")
        }
    }
    fun host(environment:InvoiceEnvironment):String=when(environment){
        InvoiceEnvironment.SANDBOX->"https://api.sandbox.billit.be"
        InvoiceEnvironment.PRODUCTION->"https://api.billit.be"
        else->error("Billit ortamı doğrulanamadı.")
    }
}
