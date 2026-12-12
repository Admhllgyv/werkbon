package com.admtechnics.werkbon

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

data class BestellingDecision(val closed:Boolean,val note:String) {
    init { require(note.length<=500) }
}

internal data class PendingBestelling(
    val source:WeeklyFinance.Source,val key:String,val keys:Set<String>,val decision:BestellingDecision
)

@Composable
internal fun PendingBestellingRow(
    row:PendingBestelling, modifier:Modifier=Modifier, onOpen:(()->Unit)?=null,
    onDecision:(String,Boolean)->Unit
) {
    var editing by remember(row.key){mutableStateOf(false)}
    var note by remember(row.decision){mutableStateOf(row.decision.note)}
    val source=row.source
    val details=listOf("${source.year} / W${source.week}",money(source.subtotal),row.decision.note)
        .filter{it.isNotBlank()}.joinToString(" · ")
    AdmListRow(source.label,details,Icons.Default.Schedule,modifier=modifier,onClick=onOpen?:{editing=true},trailing={
        IconButton({editing=true}){Icon(Icons.Default.Edit,"Bestelling bekleyen kaydı düzenle")}
    })
    if(editing)AdmSheet("Bestelling durumu",{editing=false},source.label){
        AdmField("Not",note,{note=it.take(500)})
        AdmAction("Notu kaydet",{onDecision(note,row.decision.closed);editing=false})
        AdmAction(if(row.decision.closed)"Bestelling bekleyenlere geri al" else "Bekleyenlerden gizle",{
            onDecision(note,!row.decision.closed);editing=false
        },primary=false)
    }
}
