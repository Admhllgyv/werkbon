package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal fun JSONObject.operationRows(key:String):List<JSONObject>{
    val rows=getJSONArray(key)
    require(rows.length()<=10000)
    return (0 until rows.length()).map{rows.getJSONObject(it)}
}
internal data class TeamOperationCounts(val incoming:Int?,val imported:Int?,val missing:Int?,val leaves:Int?,val returned:Int?,val incomingOther:Int?=null,val importedReceipts:Int?=null,
    val history:JSONObject?=null,val correctionCount:Int=0){
    fun visibleReturned(ctx:Context,url:String):Int? = history?.let{data->
        runCatching{
            TeamHistoryDismissals.visible(ctx,url,"work",data.operationRows("entries")).size+
                TeamHistoryDismissals.visible(ctx,url,"whatsapp",data.operationRows("unmapped")).size+correctionCount
        }.getOrNull()
    }?:returned
}
internal suspend fun loadTeamCounts(session:TeamConnection):TeamOperationCounts{
    val api=TeamApi(session)
    suspend fun read(path:String):JSONObject?=try{api.json(path)}
        catch(e:CancellationException){throw e}catch(_:Exception){null}
    val pending=read("/api/admin/pending")
    val exported=read("/api/admin/export?includeImported=true")
    val history=read("/api/admin/entry-review-history")
    val leave=read("/api/admin/leave")
    fun count(row:JSONObject?,vararg keys:String):Int?=row?.let{data->runCatching{keys.sumOf{data.operationRows(it).size}}.getOrNull()}
    val imported=exported?.let{data->runCatching{listOf("entries","receipts").sumOf{key->data.operationRows(key).count{it.optString("status") in setOf("approved","imported")}}}.getOrNull()}
    return TeamOperationCounts(count(pending,"entries","receipts","unmapped"),imported,
        count(pending,"alerts"),count(leave,"requests"),count(history,"entries","unmapped")?.let { it + (count(pending,"correctionRequests") ?: 0) },
        incomingOther=count(pending,"receipts","unmapped"),importedReceipts=count(exported,"receipts"),
        history=history,correctionCount=count(pending,"correctionRequests")?:0)
}
private val weekdays=listOf("Pzt","Sal","Çar","Per","Cum","Cmt","Paz")
private val detailDate=DateTimeFormatter.ofPattern("dd MMMM yyyy · EEEE",Locale("tr","TR"))

@Composable
internal fun TeamActualPeriodCalendar(state:AppState,work:List<ReportWork>,first:LocalDate,last:LocalDate,monthly:Boolean,
    selected:LocalDate,onSelected:(LocalDate)->Unit,refresh:Int){
    val ctx=LocalContext.current
    val session=remember{runCatching{TeamCredentials.load(ctx)}.getOrNull()}
    var remote by remember(session,first,last,refresh){mutableStateOf<JSONObject?>(null)}
    var loading by remember(session,first,last,refresh){mutableStateOf(session!=null)}
    LaunchedEffect(session,first,last,refresh){
        if(session==null)return@LaunchedEffect
        try{
            val data=TeamApi(session).json("/api/admin/calendar?start=$first&end=$last")
            data.operationRows("leaves");data.operationRows("absences");remote=data
        }catch(e:CancellationException){throw e}
        catch(_:Exception){remote=null}
        finally{loading=false}
    }
    val leaves=remote?.operationRows("leaves").orEmpty()
    val absences=remote?.operationRows("absences").orEmpty()
    val days=ChronoUnit.DAYS.between(first,last).toInt()+1
    val names=(state.workers.filter{it.isField(last)}.map{it.name}+work.map{it.entry.worker}).distinct()
    val holidays=remember(first.year,last.year){(first.year..last.year).flatMap{teamHolidays(it).entries}.associate{it.key to it.value}}
    fun leave(name:String,day:LocalDate)=leaves.any{it.optString("workerName")==name&&it.optString("status")=="approved"&&
        it.optString("startDate")<=day.toString()&&it.optString("endDate")>=day.toString()}||
        absences.any{it.optString("workerName")==name&&it.optString("workDate")==day.toString()}
    @Composable fun Cell(day:LocalDate,label:String,detail:String,worked:Boolean,modifier:Modifier){
        Surface(onClick={onSelected(day)},modifier=modifier.heightIn(min=if(monthly)58.dp else 42.dp),
            color=if(worked)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape=RoundedCornerShape(6.dp),border=BorderStroke(if(selected==day)2.dp else 1.dp,
                if(selected==day)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)){
            Column(Modifier.padding(2.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                if(label.isNotBlank())Text(label,style=MaterialTheme.typography.labelSmall,fontWeight=FontWeight.Bold,maxLines=1)
                if(detail.isNotBlank())Text(detail,fontSize=10.sp,fontWeight=if(worked)FontWeight.Bold else FontWeight.Normal,
                    color=if(worked)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    AdmCard(padding=8.dp){
        if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
        if(!monthly){
            Row(horizontalArrangement=Arrangement.spacedBy(3.dp),verticalAlignment=Alignment.CenterVertically){
                Spacer(Modifier.weight(1.7f))
                (0..6).forEach{i->val day=first.plusDays(i.toLong());Cell(day,weekdays[i],day.dayOfMonth.toString(),false,Modifier.weight(1f))}
            }
            names.forEach{name->
                Row(horizontalArrangement=Arrangement.spacedBy(3.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(name,modifier=Modifier.weight(1.7f),style=MaterialTheme.typography.labelSmall,maxLines=2)
                    (0..6).forEach{i->
                        val day=first.plusDays(i.toLong())
                        val rows=work.filter{it.date==day&&it.entry.worker==name}
                        val marker=when{rows.isNotEmpty()->hoursText(rows.sumOf{it.entry.hours()})+"s";leave(name,day)->"İzin";holidays[day].orEmpty().isNotEmpty()->"Tatil";else->"—"}
                        Cell(day,"",marker,rows.isNotEmpty(),Modifier.weight(1f))
                    }
                }
            }
        }else{
            Row{weekdays.forEach{Text(it,Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)}}
            val offset=first.dayOfWeek.value-1
            repeat((offset+days+6)/7){row->
                Row(horizontalArrangement=Arrangement.spacedBy(3.dp)){
                    repeat(7){col->
                        val index=row*7+col-offset
                        if(index !in 0 until days)Spacer(Modifier.weight(1f).height(58.dp))
                        else{
                            val day=first.plusDays(index.toLong())
                            val people=work.filter{it.date==day}.map{it.entry.worker}.distinct().size
                            Cell(day,day.dayOfMonth.toString(),when{people>0->"$people kişi";names.any{leave(it,day)}->"İzin";holidays[day].orEmpty().isNotEmpty()->"Tatil";else->"—"},people>0,Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        AdmDivider()
        Text(selected.format(detailDate),style=MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Text("BE · Belçika",color=Color(0xFF355F9F),style=MaterialTheme.typography.labelSmall)
            Text("NL · Hollanda",color=Color(0xFFAE4B16),style=MaterialTheme.typography.labelSmall)
        }
        holidays[selected].orEmpty().forEach{Text(it.country+" · "+it.label,style=MaterialTheme.typography.bodySmall)}
        names.filter{leave(it,selected)}.forEach{AdmListRow(it,"Onaylı izin / çalışılmayan gün",Icons.Default.EventAvailable)}
        val rows=work.filter{it.date==selected}
        if(rows.isEmpty())Text("Bu gün için kayıtlı çalışma yok.",style=MaterialTheme.typography.bodySmall)
        else rows.groupBy{it.entry.worker to it.entry.project}.forEach{(key,items)->
            AdmListRow(key.first,key.second,Icons.Default.PersonOutline,trailing={Text(hoursText(items.sumOf{it.entry.hours()})+" sa",color=MaterialTheme.colorScheme.primary,fontWeight=FontWeight.Bold)})
        }
        if(remote==null&&!loading)FinanceNotice("İzin ve devamsızlık bilgileri sunucudan doğrulanmadı.")
        Text("Takvimde yalnız kayıtlı gerçek saatler gösterilir. Resmî tatiller bilgilendirme amaçlıdır.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun TeamSignatureOverview(state:AppState,first:LocalDate,last:LocalDate){
    val ctx=LocalContext.current
    val session=remember{runCatching{TeamCredentials.load(ctx)}.getOrNull()}
    val weeks=remember{WeekStore.load(ctx)}
    val required=reportWork(weeks).filter{it.date>=first&&it.date<=last&&customerForProject(state,it.entry.project)?.workflow?.signatureRequired==true}
        .groupBy{Triple(it.year,it.week,it.entry.project)}
    var verified by remember{mutableStateOf<Map<Triple<Int,Int,String>,String>>(emptyMap())}
    var busy by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    Text("Yalnız imza isteyen müşterilerin çalışma dönemleri. İmzalar gerçek saatlerle bire bir eşleştiğinde geçerlidir.",style=MaterialTheme.typography.bodySmall)
    if(required.isEmpty())AdmEmpty("İmza isteyen kayıt yok","Seçili dönemde imza zorunlu çalışma bulunamadı.",Icons.Default.TaskAlt)
    required.forEach{(key,rows)->
        AdmCard{
            AdmListRow(key.third,key.first.toString()+" · W"+key.second,Icons.Default.Assignment)
            Text(verified[key]?:"Henüz doğrulanmadı",style=MaterialTheme.typography.bodySmall)
            AdmAction("İmzaları doğrula",{
                val connection=session?:return@AdmAction
                scope.launch{
                    busy=true
                    try{
                        val result=TeamPdfSignatures.load(ctx,state,connection,key.third,weeks,key.first,key.second)
                        val periodRows=weeks["${key.first}-W${key.second}"].orEmpty().filter{it.project==key.third}
                        val coverage=TeamSignatureCoverage.coverage(periodRows,mondayOf(key.first,key.second),result.signatures)
                        verified=verified+(key to (when{
                            coverage.totalMinutes>0&&coverage.signedMinutes==coverage.totalMinutes->"Tam doğrulanmış"
                            coverage.signedMinutes>0->"Kısmi imza"
                            else->"Geçerli imza bulunamadı"
                        }+" · "+hoursText(coverage.signedMinutes/60.0)+"/"+hoursText(coverage.totalMinutes/60.0)+" sa"))
                    }catch(e:CancellationException){throw e}
                    catch(_:Exception){verified=verified+(key to "İmza kaynağı doğrulanamadı.")}
                    finally{busy=false}
                }
            },icon=Icons.Default.Check,primary=false,enabled=session!=null&&!busy)
        }
    }
}
