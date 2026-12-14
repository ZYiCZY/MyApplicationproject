package com.example.myapplicationproject.wake

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplicationproject.R
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.*

class WakeRingFragment : Fragment(R.layout.fragment_wake_ring) {
    private val mutex=Mutex()
    private var rendered: WakeAlarm?=null
    private var routed=false
    companion object { fun newInstance(id: String)=WakeRingFragment().apply { arguments=Bundle().apply { putString("id",id) } } }
    override fun onViewCreated(v: View,s: Bundle?) {
        val id=requireArguments().getString("id") ?: return
        val c=requireContext().applicationContext
        requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if(Build.VERSION.SDK_INT>=27) { requireActivity().setShowWhenLocked(true);requireActivity().setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        fun change(action: (WakeAlarm)->WakeAlarm) {
            viewLifecycleOwner.lifecycleScope.launch {
                mutex.withLock {
                    try {
                        val next=withContext(Dispatchers.IO) { WakeStore(c).use { store -> store.change(id) { old ->
                            if(old.status!=WakeStatus.RINGING || old.startedAt==0L) old else {
                                val changed=action(old)
                                if(WakeRules.canFinish(changed))changed.copy(status=WakeStatus.COMPLETED,finishedAt=System.currentTimeMillis()) else changed
                            }
                        } } }
                        if(next!=null) render(v,next)
                    } catch(e: CancellationException) { throw e }
                    catch(_: Exception) { v.findViewById<TextView>(R.id.wakeFeedback).text="無法保存進度，請重試；需要時可用緊急停止。" }
                }
            }
        }
        v.findViewById<Button>(R.id.wakeSubmit).setOnClickListener {
            val input=v.findViewById<EditText>(R.id.wakeAnswer)
            val answer=input.text.toString().trim().toIntOrNull()
            if(answer==null) v.findViewById<TextView>(R.id.wakeFeedback).text="請輸入有效整數答案"
            else { change { WakeRules.answer(it,answer) };input.text.clear() }
        }
        v.findViewById<EditText>(R.id.wakeAnswer).setOnEditorActionListener { _,_,_ -> v.findViewById<Button>(R.id.wakeSubmit).performClick();true }
        v.findViewById<Button>(R.id.wakeDisableColor).setOnClickListener { change { it.copy(allowColor=false) } }
        v.findViewById<Button>(R.id.wakeEmergency).setOnClickListener {
            AlertDialog.Builder(requireContext()).setTitle("緊急停止鬧鐘？").setMessage("立即停止鈴聲與震動，這次會記錄為緊急停止，不計為完成挑戰。")
                .setNegativeButton("繼續挑戰",null).setPositiveButton("立即停止") { _,_ ->
                    // Service action stops audible effects first, then commits the emergency outcome.
                    requireContext().startService(Intent(requireContext(),WakeService::class.java).setAction("EMERGENCY").putExtra("id",id))
                }.show()
        }
        v.findViewById<Button>(R.id.wakeRingBack).setOnClickListener { home() }
        v.setTag(R.id.wakeGame, { index: Int -> change { a -> if(WakeRules.kind(a)==WakeKind.MEMORY)WakeRules.flip(a,index,System.currentTimeMillis()) else WakeRules.answer(a,index) } })
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while(isActive) {
                    v.findViewById<TextView>(R.id.wakeNow).text=SimpleDateFormat("HH:mm",Locale.TAIWAN).format(Date())
                    try {
                        val a=withContext(Dispatchers.IO) { WakeStore(c).use { it.get(id) } }
                        if(a==null) { v.findViewById<TextView>(R.id.wakeFeedback).text="找不到鬧鐘，請返回紀錄" }
                        else if(a.status in WakeRules.terminals) {
                            if(!routed) { routed=true;open(WakeDetailFragment.newInstance(id,a.receiver)) }
                        } else {
                            if(a.second>=0 && System.currentTimeMillis()>=a.flipUntil) {
                                change { if(it.second>=0 && System.currentTimeMillis()>=it.flipUntil)it.copy(first=-1,second=-1,flipUntil=0) else it }
                            }
                            if(rendered!=a)render(v,a)
                        }
                    } catch(e: CancellationException) { throw e }
                    catch(_: Exception) { v.findViewById<TextView>(R.id.wakeFeedback).text="讀取鬧鐘失敗，可從通知緊急停止。" }
                    delay(300)
                }
            }
        }
    }
    @Suppress("UNCHECKED_CAST")
    private fun render(v: View,a: WakeAlarm) {
        val old=rendered;rendered=a
        val waiting=a.startedAt==0L || a.status!=WakeStatus.RINGING
        v.findViewById<TextView>(R.id.wakeRingTitle).text=a.name
        v.findViewById<TextView>(R.id.wakeRingMessage).text="${WakeStore.name(a.sender)} 留給你的早安\n${a.message.ifBlank { "起床囉，準時團等你一起出發！" }}"
        val kind=WakeRules.kind(a)
        val pairs=a.matched.size/2
        v.findViewById<TextView>(R.id.wakeProgressLabel).text=if(waiting)"等待前一個鬧鐘結束，再開始這次挑戰" else
            "${kind.label}・${a.difficulty.label}　${if(kind==WakeKind.MEMORY)"配對 $pairs/${a.difficulty.pairs} · " else ""}進度 ${a.round}/${a.target}"
        v.findViewById<ProgressBar>(R.id.wakeProgress).apply { max=a.target*100;progress=a.round*100+if(kind==WakeKind.MEMORY)pairs*100/a.difficulty.pairs else 0 }
        val math=kind==WakeKind.MATH && !waiting && !a.done
        v.findViewById<View>(R.id.wakeAnswer).isVisible=math
        v.findViewById<View>(R.id.wakeSubmit).isVisible=math
        v.findViewById<View>(R.id.wakeDisableColor).isVisible=kind==WakeKind.COLOR && !waiting
        v.findViewById<TextView>(R.id.wakeFeedback).text=when {
            old!=null && a.wrong>old.wrong -> "再試一次！${if(kind==WakeKind.MEMORY)"記住位置，卡片會自動翻回。" else "答案不正確。"}"
            old!=null && a.round>old.round -> "答對了！繼續下一關。"
            else -> "完成挑戰就能停止鬧鐘。答錯累計 ${a.wrong} 次。"
        }
        val prompt=v.findViewById<TextView>(R.id.wakePrompt)
        prompt.setTextColor(ContextCompat.getColor(requireContext(),R.color.wake_ink))
        val game=v.findViewById<LinearLayout>(R.id.wakeGame);game.removeAllViews()
        val act=v.getTag(R.id.wakeGame) as? (Int)->Unit ?: return
        if(waiting || a.done) { prompt.text=if(a.done)"挑戰完成！" else "你的挑戰已保留";return }
        when(kind) {
            WakeKind.MATH -> prompt.text=WakeRules.math(a.seed,a.round,a.difficulty).text
            WakeKind.COLOR -> {
                val q=WakeRules.color(a.seed,a.round,a.difficulty)
                val names=listOf("紅色","藍色","綠色","紫色")
                val colors=listOf(R.color.quiz_red,R.color.quiz_blue,R.color.quiz_green,R.color.quiz_purple)
                prompt.text="${if(q.askWord)"請選文字寫的顏色" else "請選實際字體顏色"}\n\n${names[q.word]}"
                prompt.setTextColor(ContextCompat.getColor(requireContext(),colors[q.ink]))
                names.forEachIndexed { index,label -> game.action(label) { act(index) } }
            }
            WakeKind.MEMORY -> {
                prompt.text="找出相同水果"
                val symbols=listOf("🍎","🍋","🍇","🍒","🍓","🍉")
                val board=WakeRules.board(a)
                board.indices.chunked(3).forEach { row ->
                    val line=LinearLayout(requireContext()).apply { orientation=LinearLayout.HORIZONTAL }
                    row.forEach { index ->
                        val shown=index in a.matched || index==a.first || index==a.second
                        val b=MaterialButton(requireContext()).apply {
                            text=if(shown)symbols[board[index]] else "?";textSize=26f;minimumHeight=(72*resources.displayMetrics.density).toInt()
                            contentDescription=if(index in a.matched)"第 ${index+1} 張，已配對" else if(shown)"第 ${index+1} 張，${symbols[board[index]]}" else "翻開第 ${index+1} 張卡片"
                            isEnabled=index !in a.matched && a.second<0
                            setOnClickListener {
                                isEnabled=false
                                animate().rotationY(90f)
                                    .setDuration((resources.getInteger(android.R.integer.config_shortAnimTime)/2).toLong())
                                    .withEndAction { act(index) }.start()
                            }
                        }
                        line.addView(b,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=4 })
                    }
                    game.addView(line)
                }
            }
            WakeKind.MIXED -> error("Mixed resolves to a concrete challenge")
        }
    }
    override fun onDestroyView() {
        requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if(Build.VERSION.SDK_INT>=27) { requireActivity().setShowWhenLocked(false);requireActivity().setTurnScreenOn(false) }
        else @Suppress("DEPRECATION") requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        rendered=null;super.onDestroyView()
    }
}
