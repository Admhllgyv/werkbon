package com.admtechnics.werkbon

import android.content.Context

/** Device-local barrier, not part of an APK archive. Restoring an older local
 * snapshot must never automatically replace newer server projects/work.
 * The same file lock serializes publication acquisition and restore commit.
 */
internal object TeamRestoreGate{
    const val PREFS="adm_team_restore_gate_v1"
    const val MESSAGE="Yedek geri yüklendi. Otomatik portal eşitlemesi duraklatıldı. Önce telefon ve portal kayıtlarını karşılaştırın."
    private var publishing=false
    private fun prefs(ctx:Context)=ctx.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    fun paused(ctx:Context):Boolean=DataFiles.withLock{prefs(ctx).getBoolean("paused",false)}
    fun tryBeginPublication(ctx:Context,allowPaused:Boolean=false):Boolean=DataFiles.withLock{
        if(publishing||paused(ctx)&&!allowPaused)return@withLock false
        publishing=true;true
    }
    fun endPublication()=DataFiles.withLock{publishing=false}
    fun requireIdle()=DataFiles.withLock{check(!publishing){"Portal eşitlemesi devam ediyor; yedek geri yükleme yapılamaz."}}
    fun pauseBeforeRestore(ctx:Context)=DataFiles.withLock{
        requireIdle()
        check(prefs(ctx).edit().putBoolean("paused",true).commit()){"Güvenli geri yükleme işareti saklanamadı."}
    }
    // Called only while a user-authorized full snapshot publication holds the lease.
    fun finishReviewedPublication(ctx:Context)=DataFiles.withLock{
        check(publishing)
        check(prefs(ctx).edit().putBoolean("paused",false).commit()){"Sunucu eşitlendi; duraklatma işareti güncellenemedi."}
    }
}
