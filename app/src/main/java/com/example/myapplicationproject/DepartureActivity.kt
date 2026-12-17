package com.example.myapplicationproject

import android.app.NotificationManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.receiver.ReminderReceiver
import com.example.myapplicationproject.utils.ReminderManager
import com.example.myapplicationproject.utils.TripScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * M4「現在起身」全螢幕出門信號。
 * - 顯示動作句（現在起身，拿 ○○），不顯示「幾點有課」這類時間句
 * - 用 TextToSpeech 唸出動作句一次
 * - 滑桿拉到底才能關閉，返回鍵不能關閉
 * - 每次出門提醒最多延後一次、5 分鐘
 */
class DepartureActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TRIP_ID = "EXTRA_TRIP_ID"
        const val EXTRA_IS_SNOOZE = "EXTRA_IS_SNOOZE"
        const val EXTRA_IS_TEST = "EXTRA_IS_TEST"

        /** 由必帶物品清單產生動作句；沒有物品就提醒準備出門。 */
        fun actionSentence(mustBringItems: String): String {
            val first = mustBringItems.split(",", "，", "、").map { it.trim() }.firstOrNull { it.isNotEmpty() }
            return if (first != null) "現在起身，拿$first" else "現在起身，準備出門"
        }
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var sentenceToSpeak: String? = null
    private var spoken = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        setContentView(R.layout.activity_departure)

        val tripId = intent.getStringExtra(EXTRA_TRIP_ID).orEmpty()
        val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
        val isTest = intent.getBooleanExtra(EXTRA_IS_TEST, false)

        val tvAction = findViewById<TextView>(R.id.tvDepartureAction)
        val tvDestination = findViewById<TextView>(R.id.tvDepartureDestination)
        val btnSnooze = findViewById<Button>(R.id.btnDepartureSnooze)
        val seekBar = findViewById<SeekBar>(R.id.sbDepartureConfirm)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale.TAIWAN)
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
                if (!ttsReady) {
                    // 手機沒有中文語音時只顯示文字，並告訴使用者去哪裡下載（不自動下載）
                    android.widget.Toast.makeText(
                        this,
                        "這支手機沒有中文語音，只顯示文字。可到 設定 → 系統 → 語言 → 文字轉語音 下載「中文（台灣）」",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                speakIfReady()
            }
            // 初始化失敗就只顯示文字，不影響畫面
        }

        // 讀資料庫放在背景執行緒
        lifecycleScope.launch {
            val trip = withContext(Dispatchers.IO) {
                runCatching {
                    val trips = DatabaseHelper(this@DepartureActivity).getTrips()
                    trips.firstOrNull { it.id == tripId } ?: trips.firstOrNull()
                }.getOrNull()
            }
            val sentence = actionSentence(trip?.mustBringItems.orEmpty())
            tvAction.text = sentence
            tvDestination.text = trip?.let { "目的地：${it.destinationName}" } ?: ""
            sentenceToSpeak = sentence
            speakIfReady()
        }

        // 延後的那一次不能再延後
        if (isSnooze) {
            btnSnooze.visibility = View.GONE
        } else {
            btnSnooze.setOnClickListener {
                ReminderManager.scheduleReminder(
                    context = this,
                    tripId = tripId,
                    title = "出門提醒（延後 5 分鐘）",
                    message = "現在出門",
                    triggerTime = System.currentTimeMillis() + 5 * 60 * 1000L,
                    requestCode = TripScheduler.REQUEST_CODE_SNOOZE,
                    isSnooze = true,
                    isTest = isTest
                )
                Toast.makeText(this, "5 分鐘後再提醒你一次", Toast.LENGTH_SHORT).show()
                closeScreen()
            }
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {
                if (bar == null) return
                if (bar.progress >= 95) {
                    Toast.makeText(this@DepartureActivity, "出發吧！", Toast.LENGTH_SHORT).show()
                    closeScreen()
                } else {
                    bar.progress = 0
                }
            }
        })

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                Toast.makeText(this@DepartureActivity, "請把滑桿滑到底，確認已起身", Toast.LENGTH_SHORT).show()
            }
        })
    }

    private fun speakIfReady() {
        val sentence = sentenceToSpeak ?: return
        if (ttsReady && !spoken) {
            spoken = true
            tts?.speak(sentence, TextToSpeech.QUEUE_FLUSH, null, "departure")
        }
    }

    private fun closeScreen() {
        getSystemService(NotificationManager::class.java).cancel(ReminderReceiver.DEPARTURE_NOTIFICATION_ID)
        finish()
    }

    private fun showOverLockScreen() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            // 顯示在鎖定畫面上方並點亮螢幕；不要求解鎖，起身確認後手機仍維持鎖定
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }
}
