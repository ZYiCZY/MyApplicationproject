package com.example.myapplicationproject.wake

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.*
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplicationproject.MainActivity
import com.example.myapplicationproject.R
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

internal fun stamp(time: Long) = SimpleDateFormat("MM/dd（EEE）HH:mm",Locale.TAIWAN).format(Date(time))
internal fun Fragment.open(f: Fragment) = (requireActivity() as MainActivity).openDetailFragment(f)
internal fun Fragment.home() = (requireActivity() as MainActivity).closeDetailFragment()
internal fun LinearLayout.action(label: String,primary: Boolean=false,block: () -> Unit) {
    val b=MaterialButton(context,null,if(primary)com.google.android.material.R.attr.materialButtonStyle
        else com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        text=label;minHeight=(52*resources.displayMetrics.density).toInt()
        setOnClickListener { block() }
    }
    addView(b,LinearLayout.LayoutParams(-1,-2).apply { topMargin=(8*resources.displayMetrics.density).toInt() })
}
internal fun Fragment.observe(vm: WakeViewModel,render: (WakeUiState) -> Unit) {
    viewLifecycleOwner.lifecycleScope.launch {
        viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.state.collect { render(it) } }
    }
}
internal fun showError(v: TextView,error: String?) { v.isVisible=error!=null;v.text=error.orEmpty() }

class WakeHubFragment : Fragment(R.layout.fragment_wake_hub) {
    private val vm: WakeViewModel by viewModels()
    private var demo=false
    private var actor=WakeStore.DEMO_A
    private val peer get()=if(actor==WakeStore.DEMO_A)WakeStore.DEMO_B else WakeStore.DEMO_A
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState);demo=savedInstanceState?.getBoolean("demo") ?: false
        actor=savedInstanceState?.getString("actor") ?: WakeStore.DEMO_A
    }
    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState);outState.putBoolean("demo",demo);outState.putString("actor",actor) }
    override fun onViewCreated(v: View,s: Bundle?) {
        v.findViewById<View>(R.id.wakeDemoArea).isVisible=demo
        v.findViewById<Button>(R.id.wakeCreateSelf).setOnClickListener { open(WakeEditorFragment.newInstance(WakeStore.SELF,WakeStore.SELF)) }
        v.findViewById<Button>(R.id.wakeDemo).apply { text=if(demo)"關閉好友展示" else "開啟好友互動展示";setOnClickListener {
            demo=!demo;v.findViewById<View>(R.id.wakeDemoArea).isVisible=demo;text=if(demo)"關閉好友展示" else "開啟好友互動展示";refresh()
        } }
        val spinner=v.findViewById<Spinner>(R.id.wakeActor)
        spinner.adapter=ArrayAdapter(requireContext(),android.R.layout.simple_spinner_dropdown_item,listOf("橙橙（單機展示）","小葵（單機展示）"))
        spinner.setSelection(if(actor==WakeStore.DEMO_A)0 else 1)
        spinner.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
            override fun onItemSelected(p: AdapterView<*>?,view: View?,position: Int,id: Long) {
                actor=if(position==0)WakeStore.DEMO_A else WakeStore.DEMO_B;refresh()
            }
        }
        v.findViewById<Button>(R.id.wakeCreateFriend).setOnClickListener { open(WakeEditorFragment.newInstance(actor,peer)) }
        v.findViewById<Button>(R.id.wakeSavePermission).setOnClickListener {
            vm.permission(WakePermission(actor,peer,v.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.wakeAuthorize).isChecked,
                v.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.wakeShare).isChecked,
                v.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.wakeColor).isChecked)) {
                Toast.makeText(requireContext(),"接收授權已儲存；既有已接受鬧鐘可從紀錄個別取消",Toast.LENGTH_LONG).show();refresh()
            }
        }
        v.findViewById<Button>(R.id.wakeExact).setOnClickListener {
            launchSettings(if(Build.VERSION.SDK_INT>=31)Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM else Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        }
        v.findViewById<Button>(R.id.wakeFullScreen).setOnClickListener {
            launchSettings(if(Build.VERSION.SDK_INT>=34)Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT else Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        }
        v.findViewById<Button>(R.id.wakeNotification).setOnClickListener {
            if(Build.VERSION.SDK_INT<26) {
                launchSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                return@setOnClickListener
            }
            val intent=Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,requireContext().packageName)
            runCatching { startActivity(intent) }.onFailure { launchSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }
        }
        observe(vm) { state ->
            showError(v.findViewById(R.id.wakeError),state.error)
            v.findViewById<Button>(R.id.wakeSavePermission).isEnabled=!state.busy
            state.permission?.takeIf { it.owner==actor }?.let { p ->
                v.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.wakeAuthorize).isChecked=p.allowed
                v.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.wakeShare).isChecked=p.share
                v.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.wakeColor).isChecked=p.color
            }
            v.findViewById<TextView>(R.id.wakePeerLabel).text="目前以${WakeStore.name(actor)}管理：來自${WakeStore.name(peer)}的邀請"
            v.findViewById<Button>(R.id.wakeCreateFriend).text="叫醒${WakeStore.name(peer)}（單機展示）"
            val identity=if(demo)actor else WakeStore.SELF
            val all=state.alarms.filter { it.sender==identity || it.receiver==identity }
            val completed=all.filter { it.receiver==identity && it.status==WakeStatus.COMPLETED }
            val badges=buildList {
                if(completed.isNotEmpty())add("準時起床 × ${completed.size}")
                if(completed.any { it.finishedAt-it.startedAt<60_000 })add("速解達人")
                if(completed.any { it.kind==WakeKind.MEMORY && it.wrong==0 })add("記憶高手")
            }
            v.findViewById<TextView>(R.id.wakeAchievements).text=if(badges.isEmpty())"完成第一個挑戰，收下今天的準時鼓勵。" else badges.joinToString("　／　")
            val list=v.findViewById<LinearLayout>(R.id.wakeList);list.removeAllViews()
            if(all.isEmpty()) list.addView(TextView(requireContext()).apply { text="還沒有起床約定。從上方設定一個鬧鐘，或開啟好友展示。";textSize=16f;setPadding(0,24,0,24) })
            all.forEach { a ->
                val privateResult=a.sender==identity && a.receiver!=identity && !a.share && a.status in WakeRules.terminals
                val status=if(privateResult)"成果未分享" else a.status.label
                list.action("${stamp(a.triggerAt)}　$status\n${a.name}\n${WakeStore.name(a.sender)} → ${WakeStore.name(a.receiver)}") {
                    open(WakeDetailFragment.newInstance(a.id,identity))
                }
            }
        }
    }
    private fun launchSettings(action: String) {
        runCatching { startActivity(Intent(action,Uri.parse("package:${requireContext().packageName}"))) }
            .onFailure { Toast.makeText(requireContext(),"此裝置未提供該設定頁，請從應用程式設定開啟",Toast.LENGTH_LONG).show() }
    }
    private fun refresh() { vm.load(actor,peer) }
    override fun onResume() {
        super.onResume()
        view?.let { v ->
            val c=requireContext()
            val full=Build.VERSION.SDK_INT<34 || c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            v.findViewById<TextView>(R.id.wakePermissionSummary).text="精確鬧鐘：${if(WakeScheduler.exact(c))"已允許" else "未允許，接受後暫不排程"}\n通知：${if(NotificationManagerCompat.from(c).areNotificationsEnabled())"已開啟" else "未開啟，請先允許"}\n全螢幕：${if(full)"可使用" else "未允許，改從通知開啟"}\n重新開機後需先解鎖；強制停止 App 後請重新開啟。"
        }
        vm.restore { refresh() }
    }
}

class WakeEditorFragment : Fragment(R.layout.fragment_wake_editor) {
    private val vm: WakeViewModel by viewModels()
    private var time=System.currentTimeMillis()+86_400_000
    private var audio: WakeAudio?=null
    private var previewJob: Job?=null
    companion object { fun newInstance(sender: String,receiver: String)=WakeEditorFragment().apply { arguments=Bundle().apply { putString("sender",sender);putString("receiver",receiver) } } }
    override fun onCreate(s: Bundle?) { super.onCreate(s);time=s?.getLong("time") ?: time }
    override fun onSaveInstanceState(s: Bundle) { super.onSaveInstanceState(s);s.putLong("time",time) }
    override fun onViewCreated(v: View,s: Bundle?) {
        val sender=requireArguments().getString("sender") ?: WakeStore.SELF
        val receiver=requireArguments().getString("receiver") ?: WakeStore.SELF
        audio=WakeAudio(requireContext())
        v.findViewById<TextView>(R.id.wakeRecipient).text=if(sender==receiver)"本機鬧鐘・接收者：我自己" else "單機展示・${WakeStore.name(sender)} → ${WakeStore.name(receiver)}\n需要切換到接收者身分接受邀請。"
        fun spinner(id: Int,labels: List<String>) { v.findViewById<Spinner>(id).adapter=ArrayAdapter(requireContext(),android.R.layout.simple_spinner_dropdown_item,labels) }
        spinner(R.id.wakeTone,WakeAudio.labels);spinner(R.id.wakeKind,WakeKind.entries.map { it.label })
        spinner(R.id.wakeDifficulty,WakeDifficulty.entries.map { it.label });spinner(R.id.wakeCount,listOf("3 題／關","5 題／關","10 題／關"))
        v.findViewById<Spinner>(R.id.wakeKind).onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(p: AdapterView<*>?)=Unit
            override fun onItemSelected(p: AdapterView<*>?,view: View?,position: Int,id: Long) {
                v.findViewById<TextView>(R.id.wakeKindHelp).text=listOf("加減、整除與混合運算；答對指定題數。","找出相同水果，簡單 3 組、普通 4 組、困難 6 組。","依題目辨識字體顏色或文字；可改選其他挑戰。","輪流安排數學、翻牌、顏色；停用顏色時自動排除。")[position]
            }
        }
        fun updateTime() {
            v.findViewById<Button>(R.id.wakeDate).text=SimpleDateFormat("yyyy/MM/dd EEEE",Locale.TAIWAN).format(Date(time))
            v.findViewById<Button>(R.id.wakeTime).text=SimpleDateFormat("HH:mm:ss",Locale.TAIWAN).format(Date(time))
            v.findViewById<TextView>(R.id.wakeZone).text="時區：${TimeZone.getDefault().id}。儲存為絕對時間，旅行時不自動改時刻。"
        }
        updateTime()
        v.findViewById<Button>(R.id.wakeDate).setOnClickListener {
            val cal=Calendar.getInstance().apply { timeInMillis=this@WakeEditorFragment.time }
            DatePickerDialog(requireContext(),{ _,y,m,d -> cal.set(y,m,d);time=cal.timeInMillis;updateTime() },cal.get(Calendar.YEAR),cal.get(Calendar.MONTH),cal.get(Calendar.DAY_OF_MONTH)).apply { datePicker.minDate=System.currentTimeMillis()-1000;show() }
        }
        v.findViewById<Button>(R.id.wakeTime).setOnClickListener {
            val cal=Calendar.getInstance().apply { timeInMillis=this@WakeEditorFragment.time }
            TimePickerDialog(requireContext(),{ _,h,m -> cal.set(Calendar.HOUR_OF_DAY,h);cal.set(Calendar.MINUTE,m);cal.set(Calendar.SECOND,0);cal.set(Calendar.MILLISECOND,0);time=cal.timeInMillis;updateTime() },cal.get(Calendar.HOUR_OF_DAY),cal.get(Calendar.MINUTE),true).show()
        }
        v.findViewById<Button>(R.id.wakeSoon).setOnClickListener { time=System.currentTimeMillis()+60_000;updateTime() }
        v.findViewById<Button>(R.id.wakePreview).setOnClickListener {
            previewJob?.cancel()
            if(audio?.play(WakeAudio.ids[v.findViewById<Spinner>(R.id.wakeTone).selectedItemPosition],false)!=true)
                Toast.makeText(requireContext(),"無法播放鈴聲，請檢查系統音量",Toast.LENGTH_LONG).show()
            previewJob=viewLifecycleOwner.lifecycleScope.launch { delay(5000);audio?.stop() }
        }
        v.findViewById<Button>(R.id.wakePreviewStop).setOnClickListener { previewJob?.cancel();audio?.stop() }
        v.findViewById<Button>(R.id.wakeEditorBack).setOnClickListener { home() }
        v.findViewById<Button>(R.id.wakeSave).setOnClickListener {
            val name=v.findViewById<EditText>(R.id.wakeName).text.toString()
            val message=v.findViewById<EditText>(R.id.wakeMessage).text.toString()
            val tone=WakeAudio.ids[v.findViewById<Spinner>(R.id.wakeTone).selectedItemPosition]
            val kind=WakeKind.entries[v.findViewById<Spinner>(R.id.wakeKind).selectedItemPosition]
            val difficulty=WakeDifficulty.entries[v.findViewById<Spinner>(R.id.wakeDifficulty).selectedItemPosition]
            val count=listOf(3,5,10)[v.findViewById<Spinner>(R.id.wakeCount).selectedItemPosition]
            AlertDialog.Builder(requireContext()).setTitle("確認起床約定").setMessage("接收者：${WakeStore.name(receiver)}\n${stamp(time)}\n$name\n${kind.label}・${difficulty.label}・${if(kind==WakeKind.MEMORY)"1 盤" else "$count 題／關"}\n鈴聲：${WakeAudio.labels[WakeAudio.ids.indexOf(tone)]}\n$message\n\n${if(sender==receiver)"儲存本機鬧鐘" else "單機展示：不會跨手機傳送"}")
                .setNegativeButton("再改一下",null).setPositiveButton("確認儲存") { _,_ ->
                    vm.create(sender,receiver,time,name,message,tone,v.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.wakeVibrate).isChecked,kind,difficulty,count) { savedId ->
                        open(WakeDetailFragment.newInstance(savedId,sender))
                    }
                }.show()
        }
        observe(vm) { state -> showError(v.findViewById(R.id.wakeEditorError),state.error);v.findViewById<Button>(R.id.wakeSave).isEnabled=!state.busy }
    }
    override fun onStop() { previewJob?.cancel();audio?.stop();super.onStop() }
}

class WakeDetailFragment : Fragment(R.layout.fragment_wake_detail) {
    private val vm: WakeViewModel by viewModels()
    companion object { fun newInstance(id: String,actor: String)=WakeDetailFragment().apply { arguments=Bundle().apply { putString("id",id);putString("actor",actor) } } }
    override fun onViewCreated(v: View,s: Bundle?) {
        val id=requireArguments().getString("id") ?: return
        val actor=requireArguments().getString("actor") ?: WakeStore.SELF
        fun refresh()=vm.load()
        v.findViewById<Button>(R.id.wakeDetailBack).setOnClickListener { home() }
        observe(vm) { state ->
            showError(v.findViewById(R.id.wakeDetailError),state.error)
            val a=state.alarms.find { it.id==id } ?: return@observe
            val privateResult=actor!=a.receiver && !a.share && a.status in WakeRules.terminals
            v.findViewById<TextView>(R.id.wakeDetailTitle).text=if(a.status==WakeStatus.COMPLETED && !privateResult)"醒來了，準時出發吧！" else a.name
            v.findViewById<TextView>(R.id.wakeDetailStatus).text=if(privateResult)"接收者未同意分享成果" else a.status.label
            val result=if(a.status in WakeRules.terminals && !privateResult) "\n\n結束時間：${stamp(a.finishedAt)}\n挑戰耗時：${if(a.startedAt>0)(a.finishedAt-a.startedAt).coerceAtLeast(0)/1000 else 0} 秒\n完成：${a.round}/${a.target} 關\n答對／成功配對：${a.correct}\n答錯：${a.wrong} 次\n${if(a.status==WakeStatus.COMPLETED)"今天的準時，從這一刻開始。" else "下次再一起完成挑戰。"}" else if(a.status==WakeStatus.ACCEPTED)"\n\n尚未排程：請確認通知和精確鬧鐘權限已開啟，再按重新排程。" else ""
            v.findViewById<TextView>(R.id.wakeDetailBody).text="${a.name}\n${WakeStore.name(a.sender)} → ${WakeStore.name(a.receiver)}\n${stamp(a.triggerAt)}\n時區：${a.zone}\n${a.kind.label}・${a.difficulty.label}\n${WakeAudio.labels[WakeAudio.ids.indexOf(a.tone).coerceAtLeast(0)]}・${if(a.vibrate)"震動開啟" else "震動關閉"}\n\n好友留言\n${a.message.ifBlank { "準時見，一起加油！" }}$result\n\n${if(a.sender.startsWith("demo:"))"單機展示資料，沒有跨手機連線。" else "本機起床鬧鐘。"}"
            val actions=v.findViewById<LinearLayout>(R.id.wakeDetailActions);actions.removeAllViews()
            if(!state.busy) {
                if(a.status==WakeStatus.INVITED && actor==a.receiver) {
                    actions.action("接受並安排本機鬧鐘",true) { vm.accept(id,actor) { refresh() } }
                    actions.action("拒絕邀請") { vm.cancel(id,actor,true) { refresh() } }
                }
                if(a.status in setOf(WakeStatus.INVITED,WakeStatus.ACCEPTED,WakeStatus.SCHEDULED)) actions.action("取消這個鬧鐘") {
                    AlertDialog.Builder(requireContext()).setTitle("取消起床約定？").setMessage("取消後不會再響鈴。").setNegativeButton("保留",null)
                        .setPositiveButton("取消鬧鐘") { _,_ -> vm.cancel(id,actor,false) { refresh() } }.show()
                }
                if(a.status==WakeStatus.ACCEPTED && actor==a.receiver) actions.action("權限已開啟，重新排程",true) { vm.restore { refresh() } }
                if(a.status==WakeStatus.RINGING && actor==a.receiver) actions.action("返回起床挑戰",true) { open(WakeRingFragment.newInstance(id)) }
            }
        }
        refresh()
    }
}
