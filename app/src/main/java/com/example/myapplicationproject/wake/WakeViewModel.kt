package com.example.myapplicationproject.wake

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.TimeZone
import java.util.UUID

data class WakeUiState(val alarms: List<WakeAlarm> = emptyList(),val busy: Boolean=false,
    val error: String?=null,val permission: WakePermission?=null)

class WakeViewModel(app: Application) : AndroidViewModel(app) {
    private val _state=MutableStateFlow(WakeUiState())
    val state=_state.asStateFlow()
    private val mutex=Mutex()
    private val c get()=getApplication<Application>()
    fun load(owner: String=WakeStore.SELF,peer: String=WakeStore.SELF) = action {
        WakeStore(c).use { store -> _state.update { it.copy(alarms=store.list(),permission=store.permission(owner,peer)) } }
    }
    private fun action(onSuccess: (() -> Unit)?=null,block: suspend () -> Unit) {
        viewModelScope.launch {
            mutex.withLock {
                _state.update { it.copy(busy=true,error=null) }
                try {
                    withContext(Dispatchers.IO) { block() }
                    onSuccess?.invoke()
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) { _state.update { it.copy(error=e.message ?: "操作失敗，請重試") } }
                finally { _state.update { it.copy(busy=false) } }
            }
        }
    }
    fun create(sender: String,receiver: String,time: Long,name: String,message: String,tone: String,
        vibrate: Boolean,kind: WakeKind,difficulty: WakeDifficulty,count: Int,onSuccess: (String) -> Unit) {
        val alarmId=UUID.randomUUID().toString()
        action({ onSuccess(alarmId) }) {
        WakeStore(c).use { store ->
            val p=store.permission(receiver,sender)
            val a=WakeAlarm(alarmId,sender,receiver,time,TimeZone.getDefault().id,
                name.trim(),message.trim(),tone,vibrate,kind,difficulty,count,p.share,UUID.randomUUID().hashCode(),
                status=if(sender==receiver || p.allowed) WakeStatus.ACCEPTED else WakeStatus.INVITED,allowColor=p.color)
            WakeRules.validate(a,System.currentTimeMillis())?.let { error(it) }
            LocalDemoGateway(store).invite(a)
            if(a.status==WakeStatus.ACCEPTED) schedule(store,a)
        }
        }
    }
    private fun schedule(store: WakeStore,a: WakeAlarm) {
        val ok=WakeScheduler.schedule(c,a)
        store.change(a.id) { if(it.status==WakeStatus.ACCEPTED) it.copy(status=if(ok)WakeStatus.SCHEDULED else WakeStatus.ACCEPTED) else it }
    }
    fun accept(id: String,actor: String,onSuccess: () -> Unit) = action(onSuccess) {
        WakeStore(c).use { store ->
            val a=store.change(id) {
                check(it.receiver==actor && it.status==WakeStatus.INVITED) { "只能由接收者接受待確認邀請" }
                check(it.triggerAt>System.currentTimeMillis()) { "此邀請已過期，請重新設定時間" }
                val p=store.permission(it.receiver,it.sender)
                it.copy(status=WakeStatus.ACCEPTED,share=p.share,allowColor=p.color)
            } ?: error("找不到鬧鐘")
            schedule(store,a)
        }
    }
    fun cancel(id: String,actor: String,decline: Boolean,onSuccess: () -> Unit) = action(onSuccess) {
        WakeStore(c).use { store -> store.change(id) {
            check(actor==it.receiver || actor==it.sender) { "沒有操作權限" }
            check(it.status in setOf(WakeStatus.INVITED,WakeStatus.ACCEPTED,WakeStatus.SCHEDULED)) { "此鬧鐘無法取消，響鈴中請使用緊急停止" }
            check(!decline || actor==it.receiver) { "只有接收者能拒絕" }
            it.copy(status=if(decline)WakeStatus.DECLINED else WakeStatus.CANCELLED,finishedAt=System.currentTimeMillis())
        };WakeScheduler.cancel(c,id) }
    }
    fun permission(p: WakePermission,onSuccess: () -> Unit) = action(onSuccess) {
        WakeStore(c).use { store ->
            store.permission(p)
            store.list().filter { it.receiver==p.owner && it.sender==p.peer }.forEach { a ->
                store.change(a.id) { it.copy(share=p.share,allowColor=p.color) }
            }
        }
    }
    fun restore(onSuccess: () -> Unit) = action(onSuccess) { WakeScheduler.restore(c) }
}
