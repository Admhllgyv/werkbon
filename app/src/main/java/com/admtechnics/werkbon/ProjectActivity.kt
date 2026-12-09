package com.admtechnics.werkbon

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import org.json.JSONObject
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Secondary ordering metadata only. Never changes the work/expense ledger or document history. */
internal object ProjectActivity{
    const val FILE="werkbon_project_activity.json"
    private val revision=MutableStateFlow(0L)
    val changes:StateFlow<Long> = revision
    fun load(ctx:Context):Map<String,Long> = DataFiles.withLock{
        val raw=DataFiles.readText(ctx,FILE)?:return@withLock emptyMap()
        val obj=JSONObject(raw)
        // ZIP staging historically uses an empty object for absent optional JSON files.
        if(obj.length()==0)return@withLock emptyMap()
        require(obj.getInt("version")==1)
        val rows=obj.getJSONObject("labels")
        rows.keys().asSequence().associateWith{label->
            require(label.isNotBlank())
            rows.getLong(label).also{require(it>0)}
        }
    }
    /** Compare each period as a multiset: opening, reordering and deleting do not promote projects. */
    fun <T> changedLabels(before:Map<String,List<T>>,after:Map<String,List<T>>,label:(T)->String):Set<String>{
        val changed=linkedSetOf<String>()
        for((period,items) in after){
            val old=before[period].orEmpty().groupingBy{it}.eachCount().toMutableMap()
            for(item in items){
                val n=old[item]?:0
                if(n>0)old[item]=n-1 else label(item).takeIf{it.isNotBlank()}?.let{changed.add(it)}
            }
        }
        return changed
    }
    fun record(ctx:Context,labels:Set<String>){
        if(labels.isEmpty())return
        // Primary ledger is already persisted. Ordering metadata must not turn a committed
        // work write into a reported failure that an operator might retry.
        runCatching{
            DataFiles.withLock{
                val values=load(ctx).toMutableMap()
                val stamp=maxOf(System.currentTimeMillis(),(values.values.maxOrNull()?:0L)+1L)
                labels.forEach{values[it]=stamp}
                val obj=JSONObject();values.forEach{(key,value)->obj.put(key,value)}
                DataFiles.writeText(ctx,FILE,JSONObject().put("version",1).put("labels",obj).toString())
                revision.value=revision.value+1
            }
        }.onFailure{android.util.Log.w("ADM-ProjectActivity","Project ordering metadata could not be updated; ledger preserved.",it)}
    }
    fun activeLabels(state:AppState,activity:Map<String,Long>,work:List<ReportWork>,expenses:List<ReportExpense>):List<String> =
        ranked(state,activity,work,expenses).filterNot{it.archived}.map(TeamProjectKeys::label)

    fun ranked(state:AppState,activity:Map<String,Long>,work:List<ReportWork>,expenses:List<ReportExpense>):List<Project>{
        val fallback=mutableMapOf<Project,Long>()
        fun remember(label:String,time:Long){
            val p=resolveProject(state,label)?:return
            fallback[p]=maxOf(fallback[p]?:0L,time)
        }
        // Old installations did not record save timestamps. Their best available fallback
        // is the latest actual work/receipt date, not opening a project.
        work.forEach{remember(it.entry.project,it.date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())}
        expenses.forEach{remember(it.expense.project,it.date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())}
        val recorded=mutableMapOf<Project,Long>()
        activity.forEach{(label,time)->resolveProject(state,label)?.let{p->recorded[p]=maxOf(recorded[p]?:0L,time)}}
        val alphabetical=orderedProjectLabels(state,state.projects.map(TeamProjectKeys::label)).withIndex().associate{it.value to it.index}
        return state.projects.sortedWith(compareBy<Project>{it.archived}.thenByDescending{
            maxOf(it.createdAt,recorded[it]?:fallback[it]?:0L)
        }.thenBy{alphabetical[TeamProjectKeys.label(it)]?:Int.MAX_VALUE})
    }
}

/** Shared work/receipt picker order, based on saved activity, never on opening a form. */
@Composable
internal fun rememberActiveProjectLabels(state:AppState):List<String>{
    val ctx=LocalContext.current
    val workRevision by WeekStore.changes.collectAsState()
    val expenseRevision by ExpenseStore.changes.collectAsState()
    val activityRevision by ProjectActivity.changes.collectAsState()
    return remember(ctx,state.projects,workRevision,expenseRevision,activityRevision){
        // The optional ordering index must not make manual entry unavailable.
        val activity=runCatching{ProjectActivity.load(ctx)}.getOrDefault(emptyMap())
        ProjectActivity.activeLabels(state,activity,reportWork(WeekStore.load(ctx)),reportExpenses(ExpenseStore.load(ctx)))
    }
}
