package com.admtechnics.werkbon

import android.content.Context
import org.json.JSONObject
import kotlinx.coroutines.CancellationException

/** Local staff lifecycle owns the current roster. Remote account IDs are used
 * only for authenticated communication and exact access revocation. */
internal object TeamStaffRoster {
    fun current(workers:List<Worker>)=workers.filter{it.profile.active}
    fun retire(worker:Worker,url:String?)=worker.copy(profile=worker.profile.copy(
        active=false,portalRetirement=url.orEmpty()))
    fun reactivate(worker:Worker):Worker=worker.copy(profile=worker.profile.copy(active=true,portalRetirement=null))
    fun canRemoveUnused(ctx:Context,worker:Worker):Boolean =
        !worker.profile.active&&worker.profile.portalRetirement==""&&
            !TeamWorkerLinks.hasSavedAccount(ctx,worker.name)&&
            worker.payRevisions.isEmpty()&&worker.payTerms.none{!it.kind.hourly}&&
            WeekStore.load(ctx).values.none{rows->rows.any{it.worker==worker.name}}
    fun employeeAccounts(users:List<JSONObject>)=users.filter{row->
        row.optString("role")=="employee"&&row.optString("id").isNotBlank()&&
            users.count{it.optString("id")==row.optString("id")}==1
    }
    fun currentAccount(worker:Worker,users:List<JSONObject>,confirmed:String="",selected:String=""):JSONObject?{
        if(!worker.profile.active)return null
        return WorkerAccountResolution.bound(worker.name,confirmed,selected,users)?.takeIf{
            it.optString("role") in setOf("employee","admin")&&it.optBoolean("active")
        }
    }
    // Never use a display name, an unconfirmed draft, or an account on a
    // different portal to close a login. Retired payroll/history is untouched.
    fun retirementTarget(worker:Worker,url:String,users:List<JSONObject>,confirmed:String,selected:String):JSONObject?{
        val target=worker.profile.portalRetirement?:return null
        if(worker.profile.active||target.isNotEmpty()&&target!=url||target.isEmpty()&&confirmed.isBlank())return null
        return WorkerAccountResolution.bound(worker.name,confirmed,selected,users)?.takeIf{
            it.optString("role")=="employee"
        }
    }
    fun pendingRetirements(workers:List<Worker>,url:String,users:List<JSONObject>,
        confirmed:Map<String,String>,selected:Map<String,String>):List<Worker> =
        workers.filter{w->
            val target=w.profile.portalRetirement
            if(w.profile.active||target==null)return@filter false
            // Retiring the local staff profile never disables a management login.
            if(WorkerAccountResolution.bound(w.name,confirmed[w.name].orEmpty(),selected[w.name].orEmpty(),users)?.optString("role")=="admin")return@filter false
            val row=retirementTarget(w,url,users,confirmed[w.name].orEmpty(),selected[w.name].orEmpty())
            if(row!=null)return@filter row.optBoolean("active")
            confirmed[w.name].orEmpty().isNotBlank()||selected[w.name].orEmpty().isNotBlank()||
                users.any{it.optString("apkSourceWorker")==w.name&&it.optBoolean("active")}
        }
    suspend fun closeRetired(ctx:Context,session:TeamConnection,users:List<JSONObject>):Int{
        val state=DataFiles.withLock{Store.load(ctx)}
        val names=state.workers.map{it.name}
        val confirmed=TeamWorkerLinks.confirmed(ctx,session.url,names)
        val selected=TeamWorkerLinks.selection(ctx,session.url,names)
        val pending=pendingRetirements(state.workers,session.url,users,confirmed,selected)
        var remaining=pending.size
        for(w in pending){
            val account=retirementTarget(w,session.url,users,confirmed[w.name].orEmpty(),selected[w.name].orEmpty())?:continue
            val id=account.optString("id")
            // Recheck local intent immediately before each individual request.
            if(TeamCredentials.load(ctx)!=session||Store.load(ctx).workers.none{it==w})continue
            if(confirmed.any{(name,v)->name!=w.name&&v==id}||selected.any{(name,v)->name!=w.name&&v==id})continue
            try{
                val answer=TeamApi(session).json("/api/admin/apk-worker-deactivate","PUT",
                    JSONObject().put("userId",id).put("name",w.name))
                require(answer.getBoolean("ok")&&!answer.getBoolean("active")&&answer.getString("userId")==id)
                remaining--
            }catch(e:CancellationException){throw e}
            catch(_:Exception){/* Keep the local retirement marker for the next sync. */}
        }
        return remaining
    }
}
