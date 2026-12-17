package com.example.myapplicationproject

import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.models.Trip
import com.example.myapplicationproject.models.TripLog
import com.example.myapplicationproject.utils.CheckInStore
import com.example.myapplicationproject.utils.EtaAudience
import com.example.myapplicationproject.utils.EtaRules
import com.example.myapplicationproject.utils.EtaShareStore
import com.example.myapplicationproject.utils.GeofenceHelper
import com.example.myapplicationproject.utils.TimeCalculator
import com.example.myapplicationproject.utils.TripScheduler
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

// 【準時出門助手】首頁 - 行程倒推時間計算 (M1/M2)、必帶清單 (M5)、4階段打卡與ETA分享
class HomeFragment : Fragment() {

    private lateinit var dbHelper: DatabaseHelper
    private var currentTrip: Trip? = null

    private var selectedHour: Int = 8
    private var selectedMinute: Int = 0

    // 重新整理行程時間顯示；畫面建立後才有值
    private var refreshTripDisplay: (() -> Unit)? = null

    /**
     * 【動態註冊】timeTickReceiver
     * 接收廣播：Intent.ACTION_TIME_TICK（系統每分鐘整點發出一次）
     * 註冊方式：onResume 用 ContextCompat.registerReceiver 註冊，onPause 時 unregisterReceiver；
     * 只有使用者正在看首頁時才接收，離開畫面就不再耗電，也不會造成記憶體洩漏。
     * 用途：每分鐘更新「距離出門還有 N 分鐘」與起身／出門時間。（期末報告用）
     */
    private val timeTickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_TIME_TICK) refreshTripDisplay?.invoke()
        }
    }
    private var tickRegistered = false

    // S1：重新計算「預計會晚到」卡片；畫面建立後才有值
    private var refreshLateCard: (() -> Unit)? = null

    // 依 CheckInStore 重畫四個打卡按鈕；畫面建立後才有值
    private var renderCheckIn: (() -> Unit)? = null

    // 定位圍欄在背景寫入打卡進度時，若正在看首頁就立即更新按鈕
    private val checkInListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        view?.post { renderCheckIn?.invoke() }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_home, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        dbHelper = DatabaseHelper(requireContext())
        view.findViewById<Button>(R.id.btnWakeFriend).setOnClickListener {
            (requireActivity() as MainActivity).openDetailFragment(com.example.myapplicationproject.wake.WakeHubFragment())
        }

        val etDestinationName = view.findViewById<EditText>(R.id.etDestinationName)
        val btnPickArrivalTime = view.findViewById<Button>(R.id.btnPickArrivalTime)
        val tvSelectedArrivalTime = view.findViewById<TextView>(R.id.tvSelectedArrivalTime)
        val etTravelMins = view.findViewById<EditText>(R.id.etTravelMins)
        val spinnerTransportMode = view.findViewById<Spinner>(R.id.spinnerTransportMode)
        val etMustBringItems = view.findViewById<EditText>(R.id.etMustBringItems)
        val btnSaveTrip = view.findViewById<Button>(R.id.btnSaveTrip)

        val tvMeetingName = view.findViewById<TextView>(R.id.tvMeetingName)
        val tvMeetingLocation = view.findViewById<TextView>(R.id.tvMeetingLocation)
        val tvPersonalizedLabel = view.findViewById<TextView>(R.id.tvPersonalizedLabel)
        val tvPrepTime = view.findViewById<TextView>(R.id.tvPrepTime)
        val tvLeaveTime = view.findViewById<TextView>(R.id.tvLeaveTime)
        val tvEstimatedArrival = view.findViewById<TextView>(R.id.tvEstimatedArrival)
        val tvLastActualDuration = view.findViewById<TextView>(R.id.tvLastActualDuration)
        val tvTimeBreakdown = view.findViewById<TextView>(R.id.tvTimeBreakdown)

        val cbItem1 = view.findViewById<CheckBox>(R.id.cbItem1)
        val cbItem2 = view.findViewById<CheckBox>(R.id.cbItem2)
        val cbItem3 = view.findViewById<CheckBox>(R.id.cbItem3)

        val switchRainyDay = view.findViewById<Switch>(R.id.switchRainyDay)

        val btnStep1Prep = view.findViewById<Button>(R.id.btnStep1Prep)
        val btnStep2Leave = view.findViewById<Button>(R.id.btnStep2Leave)
        val btnStep3Park = view.findViewById<Button>(R.id.btnStep3Park)
        val btnStep4Arrive = view.findViewById<Button>(R.id.btnStep4Arrive)

        val btnShareEta = view.findViewById<Button>(R.id.btnShareEta)
        val layoutLateCard = view.findViewById<View>(R.id.layoutLateCard)
        val tvLateTitle = view.findViewById<TextView>(R.id.tvLateTitle)
        val tvLateHint = view.findViewById<TextView>(R.id.tvLateHint)
        val layoutLateShareButtons = view.findViewById<View>(R.id.layoutLateShareButtons)
        val btnRouteSetting = view.findViewById<Button>(R.id.btnRouteSetting)
        btnRouteSetting.visibility = View.GONE

        // 設定交通方式 Spinner 選項
        val transportModes = arrayOf("機車", "大眾運輸", "步行", "汽車", "腳踏車")
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, transportModes)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerTransportMode.adapter = adapter

        // 抵達時間選擇 Dialog
        btnPickArrivalTime.setOnClickListener {
            val timePicker = TimePickerDialog(
                requireContext(),
                { _, hourOfDay, minute ->
                    selectedHour = hourOfDay
                    selectedMinute = minute
                    tvSelectedArrivalTime.text = String.format(Locale.getDefault(), "抵達時間: %02d:%02d", hourOfDay, minute)
                },
                selectedHour,
                selectedMinute,
                true
            )
            timePicker.show()
        }

        refreshLateCard = { updateLateCard(layoutLateCard, tvLateTitle, tvLateHint, layoutLateShareButtons) }
        refreshTripDisplay = {
            updateTripDisplay(
                tvMeetingName, tvMeetingLocation, tvPersonalizedLabel, tvPrepTime,
                tvLeaveTime, tvEstimatedArrival, tvLastActualDuration, tvTimeBreakdown
            )
            refreshLateCard?.invoke()
        }

        // S1：會晚到時，一鍵選擇要告知的對象（預覽、可修改，確認後才開啟分享）
        view.findViewById<Button>(R.id.btnLateTeacher).setOnClickListener { showEtaShareDialog(EtaAudience.TEACHER) }
        view.findViewById<Button>(R.id.btnLateWork).setOnClickListener { showEtaShareDialog(EtaAudience.WORK) }
        view.findViewById<Button>(R.id.btnLateFriend).setOnClickListener { showEtaShareDialog(EtaAudience.FRIEND) }

        // 載入資料庫現有行程
        loadTripData(
            etDestinationName, tvSelectedArrivalTime, etTravelMins, spinnerTransportMode,
            etMustBringItems, tvMeetingName, tvMeetingLocation, tvPersonalizedLabel, tvPrepTime,
            tvLeaveTime, tvEstimatedArrival, tvLastActualDuration, tvTimeBreakdown,
            cbItem1, cbItem2, cbItem3, switchRainyDay
        )

        // 儲存 / 更新單一行程 (M1 + M5 + 排程)
        btnSaveTrip.setOnClickListener {
            val destName = etDestinationName.text.toString().trim()
            if (destName.isEmpty()) {
                Toast.makeText(requireContext(), "請輸入目的地名稱", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val travelMins = etTravelMins.text.toString().toIntOrNull() ?: 15
            val mode = spinnerTransportMode.selectedItem.toString()
            val isRainy = switchRainyDay.isChecked

            // 處理必帶物品 (最多3項，逗號分隔；留空存空字串)
            val rawMustBring = etMustBringItems.text.toString().trim()
            val formattedMustBring = if (rawMustBring.isNotBlank()) {
                rawMustBring.split(",", "，")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(3)
                    .joinToString(",")
            } else {
                ""
            }

            val prefs = requireContext().getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            val defaultPrep = prefs.getInt("pref_default_prep_mins", 20)
            val defaultLastMile = prefs.getInt("pref_default_last_mile_mins", 10)

            val nextArrivalDeadline = calculateNextOccurrenceMillis(selectedHour, selectedMinute)

            lifecycleScope.launch(Dispatchers.IO) {
                val existingTrips = dbHelper.getTrips()
                val tripId = if (existingTrips.isNotEmpty()) existingTrips.first().id else UUID.randomUUID().toString()

                val tripToSave = Trip(
                    id = tripId,
                    title = destName,
                    destinationName = destName,
                    destinationAddress = "嘉義市",
                    // 保留已設定的目的地座標（M3 定位圍欄用），第一次建立才用嘉大蘭潭預設值
                    latitude = existingTrips.firstOrNull()?.latitude ?: 23.4697,
                    longitude = existingTrips.firstOrNull()?.longitude ?: 120.4855,
                    arrivalDeadline = nextArrivalDeadline,
                    transportMode = mode,
                    prepMins = defaultPrep,
                    travelMins = travelMins,
                    lastMileMins = defaultLastMile,
                    bufferMins = 5,
                    isRainyDay = isRainy,
                    mustBringItems = formattedMustBring,
                    createdAt = System.currentTimeMillis()
                )

                dbHelper.insertTrip(tripToSave)
                TripScheduler.scheduleTripReminders(requireContext(), tripToSave)
                GeofenceHelper.sync(requireContext(), tripToSave)

                withContext(Dispatchers.Main) {
                    currentTrip = tripToSave

                    // 更新必帶物品 CheckBox
                    updateMustBringCheckBoxes(formattedMustBring, cbItem1, cbItem2, cbItem3)

                    // 更新 UI 時間與中位數標記
                    updateTripDisplay(
                        tvMeetingName, tvMeetingLocation, tvPersonalizedLabel, tvPrepTime,
                        tvLeaveTime, tvEstimatedArrival, tvLastActualDuration, tvTimeBreakdown
                    )

                    refreshLateCard?.invoke()

                    // 檢查精確鬧鐘權限
                    if (!TripScheduler.canScheduleExactAlarms(requireContext())) {
                        showExactAlarmPermissionDialog()
                    }

                    Toast.makeText(requireContext(), "行程設定與提醒排程已儲存！", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // 1. 雨天加算切換
        switchRainyDay.setOnCheckedChangeListener { _, isChecked ->
            currentTrip?.let { trip ->
                val newTrip = trip.copy(isRainyDay = isChecked)
                currentTrip = newTrip
                dbHelper.updateTripRainyMode(trip.id, isChecked)

                updateTripDisplay(
                    tvMeetingName, tvMeetingLocation, tvPersonalizedLabel, tvPrepTime,
                    tvLeaveTime, tvEstimatedArrival, tvLastActualDuration, tvTimeBreakdown
                )

                // 重新更新提醒時間
                TripScheduler.scheduleTripReminders(requireContext(), newTrip)

                val msg = if (isChecked) "已開啟雨天模式 (+10分鐘緩衝)" else "已關閉雨天模式"
                Snackbar.make(view, msg, Snackbar.LENGTH_SHORT).show()
            }
        }

        // 2. 4階段實際耗時打卡紀錄 (嚴格驗證，不可造假)
        // 進度存在 CheckInStore（手機裡）：App 被關掉不會遺失，定位圍欄 (M3) 在背景自動記錄的時間也會顯示在這裡
        renderCheckIn = {
            renderCheckInButtons(btnStep1Prep, btnStep2Leave, btnStep3Park, btnStep4Arrive)
            // 打卡（含背景自動記錄）會改變預計抵達時間
            refreshLateCard?.invoke()
        }

        btnStep1Prep.setOnClickListener {
            val trip = currentTrip
            if (trip == null) {
                Toast.makeText(requireContext(), "請先設定行程才能打卡！", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val now = System.currentTimeMillis()
            CheckInStore.update(requireContext(), now) { p ->
                if (p.startPrep != null) null else p.copy(tripId = trip.id, startPrep = now)
            }
            renderCheckIn?.invoke()
            Snackbar.make(view, "已開始準備！", Snackbar.LENGTH_SHORT).show()
        }

        btnStep2Leave.setOnClickListener {
            val trip = currentTrip
            if (trip == null) {
                Toast.makeText(requireContext(), "請先設定行程才能打卡！", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val now = System.currentTimeMillis()
            CheckInStore.update(requireContext(), now) { p ->
                if (p.leftHome != null) null else p.copy(tripId = trip.id, leftHome = now, leftHomeAuto = false)
            }
            renderCheckIn?.invoke()
            Snackbar.make(view, "已出門出發！", Snackbar.LENGTH_SHORT).show()
        }

        btnStep3Park.setOnClickListener {
            val trip = currentTrip
            if (trip == null) {
                Toast.makeText(requireContext(), "請先設定行程才能打卡！", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val now = System.currentTimeMillis()
            CheckInStore.update(requireContext(), now) { p ->
                if (p.parked != null) null else p.copy(tripId = trip.id, parked = now, parkedAuto = false)
            }
            renderCheckIn?.invoke()
            Snackbar.make(view, "已到達停車/下車地點！", Snackbar.LENGTH_SHORT).show()
        }

        btnStep4Arrive.setOnClickListener {
            val trip = currentTrip
            if (trip == null) {
                Toast.makeText(requireContext(), "請先設定行程才能打卡！", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val now = System.currentTimeMillis()
            val progress = CheckInStore.load(requireContext(), now)
            val prepStart = progress.startPrep
            val leftHome = progress.leftHome
            val parked = progress.parked

            fun minutesBetween(from: Long?, to: Long?): Int =
                if (from == null || to == null) 0 else ((to - from) / (60 * 1000L)).toInt().coerceAtLeast(1)

            val isComplete = (prepStart != null && leftHome != null && parked != null)
            val sdfDate = SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
            val dateStr = sdfDate.format(Date(now))

            if (isComplete) {
                val prepMins = minutesBetween(prepStart, leftHome)
                val travelMins = minutesBetween(leftHome, parked)
                val lastMileMins = minutesBetween(parked, now)
                val totalMins = prepMins + travelMins + lastMileMins

                val tripLog = TripLog(
                    id = UUID.randomUUID().toString(),
                    tripId = trip.id,
                    tripTitle = trip.destinationName,
                    dateText = dateStr,
                    startPrepTime = prepStart,
                    leftHomeTime = leftHome,
                    parkedTime = parked,
                    arrivedTime = now,
                    actualPrepMins = prepMins,
                    actualTravelMins = travelMins,
                    actualLastMileMins = lastMileMins,
                    actualTotalMins = totalMins,
                    isComplete = true,
                    leftHomeAuto = progress.leftHomeAuto,
                    parkedAuto = progress.parkedAuto
                )

                dbHelper.insertTripLog(tripLog)

                val autoNote = if (progress.leftHomeAuto || progress.parkedAuto) "\n（出門／停車時間由定位自動記錄）" else ""
                val alertMsg = String.format(
                    Locale.getDefault(),
                    "到達目的地！本次實際耗時記錄已儲存：\n• 準備: %d 分鐘\n• 路上: %d 分鐘\n• 最後一哩: %d 分鐘\n總計: %d 分鐘%s",
                    prepMins, travelMins, lastMileMins, totalMins, autoNote
                )

                AlertDialog.Builder(requireContext())
                    .setTitle("行程完成耗時統計")
                    .setMessage(alertMsg)
                    .setPositiveButton("確定", null)
                    .show()
            } else {
                // 只計算兩端都有真實時間的階段，缺的階段記 0，且不納入中位數
                val prepMins = minutesBetween(prepStart, leftHome)
                val travelMins = minutesBetween(leftHome, parked)
                val lastMileMins = minutesBetween(parked, now)
                val incompleteLog = TripLog(
                    id = UUID.randomUUID().toString(),
                    tripId = trip.id,
                    tripTitle = trip.destinationName,
                    dateText = dateStr,
                    startPrepTime = prepStart,
                    leftHomeTime = leftHome,
                    parkedTime = parked,
                    arrivedTime = now,
                    actualPrepMins = prepMins,
                    actualTravelMins = travelMins,
                    actualLastMileMins = lastMileMins,
                    actualTotalMins = prepMins + travelMins + lastMileMins,
                    isComplete = false,
                    leftHomeAuto = progress.leftHomeAuto,
                    parkedAuto = progress.parkedAuto
                )

                dbHelper.insertTripLog(incompleteLog)

                AlertDialog.Builder(requireContext())
                    .setTitle("打卡紀錄未完成")
                    .setMessage("因為有跳過打卡步驟，本次打卡標記為未完成紀錄，不寫入實際耗時統計。")
                    .setPositiveButton("確定", null)
                    .show()
            }

            // 清除進度、重設打卡按鈕狀態
            CheckInStore.clear(requireContext())
            renderCheckIn?.invoke()

            // 更新 UI 顯示
            updateTripDisplay(
                tvMeetingName, tvMeetingLocation, tvPersonalizedLabel, tvPrepTime,
                tvLeaveTime, tvEstimatedArrival, tvLastActualDuration, tvTimeBreakdown
            )
        }

        // 3. 預計抵達訊息分享：先選對象，預覽並可修改，確認後才開啟系統分享
        btnShareEta.setOnClickListener { showEtaShareDialog(null) }
    }

    override fun onResume() {
        super.onResume()
        if (!tickRegistered) {
            ContextCompat.registerReceiver(
                requireContext(), timeTickReceiver,
                IntentFilter(Intent.ACTION_TIME_TICK), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            tickRegistered = true
        }
        // 回到首頁時立即更新一次，不必等下一分鐘
        refreshTripDisplay?.invoke()
        CheckInStore.prefs(requireContext()).registerOnSharedPreferenceChangeListener(checkInListener)
        renderCheckIn?.invoke()
    }

    override fun onPause() {
        CheckInStore.prefs(requireContext()).unregisterOnSharedPreferenceChangeListener(checkInListener)
        if (tickRegistered) {
            requireContext().unregisterReceiver(timeTickReceiver)
            tickRegistered = false
        }
        super.onPause()
    }

    override fun onDestroyView() {
        refreshTripDisplay = null
        renderCheckIn = null
        refreshLateCard = null
        super.onDestroyView()
    }

    private fun showExactAlarmPermissionDialog() {
        AlertDialog.Builder(requireContext())
            .setTitle("需要鬧鐘與提醒權限")
            .setMessage("「準時出門助手」需要「鬧鐘與提醒」權限，才能在最晚出門時間與前一晚發送行程提醒。請在系統設定中開啟權限。")
            .setPositiveButton("前往設定") { _, _ ->
                try {
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                            data = Uri.parse("package:${requireContext().packageName}")
                        }
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${requireContext().packageName}")
                        }
                    }
                    startActivity(intent)
                } catch (e: Exception) {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${requireContext().packageName}")
                    }
                    startActivity(intent)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateMustBringCheckBoxes(
        mustBringItems: String,
        cb1: CheckBox,
        cb2: CheckBox,
        cb3: CheckBox
    ) {
        val items = mustBringItems.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isNotEmpty()) {
            cb1.visibility = View.VISIBLE
            cb1.text = items[0]
            if (items.size >= 2) {
                cb2.visibility = View.VISIBLE
                cb2.text = items[1]
            } else {
                cb2.visibility = View.GONE
            }
            if (items.size >= 3) {
                cb3.visibility = View.VISIBLE
                cb3.text = items[2]
            } else {
                cb3.visibility = View.GONE
            }
        } else {
            cb1.visibility = View.VISIBLE
            cb1.text = "無前一晚必帶物品"
            cb2.visibility = View.GONE
            cb3.visibility = View.GONE
        }
    }

    private fun hhmm(millis: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

    /**
     * S1：依目前打卡進度算預計抵達時間；會晚到才顯示卡片。
     * 已告知對方後隱藏按鈕，除非又晚了 5 分鐘以上。資料庫讀取在 IO 執行緒。
     */
    private fun updateLateCard(card: View, title: TextView, hint: TextView, buttons: View) {
        val trip = currentTrip
        if (trip == null) {
            card.visibility = View.GONE
            return
        }
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val estimate = withContext(Dispatchers.IO) {
                val logs = DatabaseHelper(appContext).getTripLogsByTripId(trip.id)
                EtaRules.currentEstimate(trip, logs, CheckInStore.load(appContext, now), now)
            }
            if (estimate == null || estimate.lateMinutes <= 0) {
                card.visibility = View.GONE
                return@launch
            }
            val shared = EtaShareStore.lastSharedEta(appContext, estimate.deadlineMillis)
            val etaText = hhmm(estimate.etaMillis)
            card.visibility = View.VISIBLE
            if (EtaRules.shouldOfferShare(estimate, shared)) {
                title.text = if (shared == null) {
                    "預計 $etaText 到，比約定晚 ${estimate.lateMinutes} 分鐘"
                } else {
                    "比剛才說的又晚了 ${(estimate.etaMillis - shared) / 60000} 分鐘：預計 $etaText 到"
                }
                hint.text = "要先跟對方說一聲嗎？會先讓你看過訊息，確認後才傳送。"
                buttons.visibility = View.VISIBLE
            } else {
                title.text = "預計 $etaText 到，比約定晚 ${estimate.lateMinutes} 分鐘"
                hint.text = "已告知對方 ${hhmm(shared ?: estimate.etaMillis)} 到。如果又晚 5 分鐘以上會再提醒你。"
                buttons.visibility = View.GONE
            }
        }
    }

    /**
     * 預計抵達訊息：audience 為 null 時先選對象。
     * 訊息可修改；按確認才開啟系統分享（不會自動傳送），並記下已告知的時間。
     */
    private fun showEtaShareDialog(audience: EtaAudience?) {
        val trip = currentTrip
        if (trip == null) {
            Toast.makeText(requireContext(), "請先設定行程", Toast.LENGTH_SHORT).show()
            return
        }
        if (audience == null) {
            val audiences = EtaAudience.values()
            AlertDialog.Builder(requireContext())
                .setTitle("要傳給誰？")
                .setItems(audiences.map { it.label }.toTypedArray()) { _, which -> showEtaShareDialog(audiences[which]) }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val (estimate, nextArrival) = withContext(Dispatchers.IO) {
                val logs = DatabaseHelper(appContext).getTripLogsByTripId(trip.id)
                Pair(
                    EtaRules.currentEstimate(trip, logs, CheckInStore.load(appContext, now), now),
                    TimeCalculator.getNextTripTimes(trip, logs, now).calcResult.estimatedArrivalAtDestination
                )
            }
            if (!isAdded) return@launch
            // 行程時段內用目前進度算；時段外（例如前一晚）用下一次行程的預估時間
            val etaMillis = estimate?.etaMillis ?: nextArrival
            val sameDay = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).let { it.format(Date(etaMillis)) == it.format(Date(now)) }
            val etaText = if (sameDay) hhmm(etaMillis) else SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(etaMillis))
            val message = EtaRules.message(audience, etaText, estimate?.lateMinutes ?: 0, trip.destinationName)

            val input = EditText(requireContext()).apply {
                setText(message)
                textSize = 16f
                minLines = 3
            }
            val container = android.widget.FrameLayout(requireContext()).apply {
                val pad = (20 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad / 2, pad, 0)
                addView(input)
            }
            AlertDialog.Builder(requireContext())
                .setTitle("傳給${audience.label}的訊息")
                .setMessage("可以先修改內容。按「確認，選擇傳送 App」才會開啟分享，不會自動傳出。")
                .setView(container)
                .setPositiveButton("確認，選擇傳送 App") { _, _ ->
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        putExtra(Intent.EXTRA_TEXT, input.text.toString())
                        type = "text/plain"
                    }
                    startActivity(Intent.createChooser(sendIntent, "選擇傳送方式（LINE、簡訊…）"))
                    if (estimate != null) {
                        EtaShareStore.markShared(appContext, estimate.deadlineMillis, estimate.etaMillis)
                        refreshLateCard?.invoke()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    /** 依手機裡的打卡進度顯示四個按鈕；自動記錄的時間標示「（自動）」 */
    private fun renderCheckInButtons(
        b1: Button, b2: Button, b3: Button, b4: Button
    ) {
        val p = CheckInStore.load(requireContext())
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        fun stamp(t: Long, auto: Boolean) = fmt.format(Date(t)) + if (auto) "（自動）" else ""

        // 已完成的按鈕維持一般文字顏色（系統預設的停用色太淡，看不清記錄時間），只降低底色透明度
        val readableColor = b4.textColors.getColorForState(intArrayOf(android.R.attr.state_enabled), b4.currentTextColor)
        fun show(b: Button, done: Boolean, label: String) {
            b.isEnabled = !done
            b.text = label
            b.setTextColor(readableColor)
            b.alpha = if (done) 0.7f else 1f
        }

        show(b1, p.startPrep != null, p.startPrep?.let { "1. 已開始準備 ${stamp(it, false)}" } ?: "1. 開始準備")
        show(b2, p.leftHome != null, p.leftHome?.let { "2. 已出門 ${stamp(it, p.leftHomeAuto)}" } ?: "2. 我出門了")
        show(b3, p.parked != null, p.parked?.let { "3. 已停車 ${stamp(it, p.parkedAuto)}" } ?: "3. 已停車下車")
        show(b4, false, "4. 到達目的地")
    }

    private fun calculateNextOccurrenceMillis(hour: Int, minute: Int): Long {
        val tz = TimeZone.getDefault()
        val now = Calendar.getInstance(tz)
        val target = Calendar.getInstance(tz).apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (target.before(now)) {
            target.add(Calendar.DAY_OF_YEAR, 1)
        }
        return target.timeInMillis
    }

    private fun loadTripData(
        etDestinationName: EditText,
        tvSelectedArrivalTime: TextView,
        etTravelMins: EditText,
        spinnerTransportMode: Spinner,
        etMustBringItems: EditText,
        tvMeetingName: TextView,
        tvMeetingLocation: TextView,
        tvPersonalizedLabel: TextView,
        tvPrepTime: TextView,
        tvLeaveTime: TextView,
        tvEstimatedArrival: TextView,
        tvLastActualDuration: TextView,
        tvTimeBreakdown: TextView,
        cbItem1: CheckBox,
        cbItem2: CheckBox,
        cbItem3: CheckBox,
        switchRainyDay: Switch
    ) {
        val trips = dbHelper.getTrips()
        if (trips.isNotEmpty()) {
            val trip = trips.first()
            currentTrip = trip

            etDestinationName.setText(trip.destinationName)
            etTravelMins.setText(trip.travelMins.toString())
            etMustBringItems.setText(trip.mustBringItems)

            val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
                timeInMillis = trip.arrivalDeadline
            }
            selectedHour = cal.get(Calendar.HOUR_OF_DAY)
            selectedMinute = cal.get(Calendar.MINUTE)
            tvSelectedArrivalTime.text = String.format(Locale.getDefault(), "抵達時間: %02d:%02d", selectedHour, selectedMinute)

            val modes = arrayOf("機車", "大眾運輸", "步行", "汽車", "腳踏車")
            val index = modes.indexOf(trip.transportMode).coerceAtLeast(0)
            spinnerTransportMode.setSelection(index)

            switchRainyDay.isChecked = trip.isRainyDay

            updateMustBringCheckBoxes(trip.mustBringItems, cbItem1, cbItem2, cbItem3)

            updateTripDisplay(
                tvMeetingName, tvMeetingLocation, tvPersonalizedLabel, tvPrepTime,
                tvLeaveTime, tvEstimatedArrival, tvLastActualDuration, tvTimeBreakdown
            )
        } else {
            currentTrip = null
            tvMeetingName.text = "尚無行程"
            tvMeetingLocation.text = "在下方設定目的地與抵達時間，安排今天的約定。"
            tvPrepTime.text = "起身時間: --:--"
            tvLeaveTime.text = "出門時間: --:--"
            tvEstimatedArrival.text = "預估抵達時間: --:--"
            tvTimeBreakdown.text = "時間拆解: 尚無資料"
            tvPersonalizedLabel.visibility = View.GONE
            tvLastActualDuration.visibility = View.GONE
            cbItem1.text = "無前一晚必帶物品"
            cbItem2.visibility = View.GONE
            cbItem3.visibility = View.GONE
        }
    }

    private fun updateTripDisplay(
        tvMeetingName: TextView,
        tvMeetingLocation: TextView,
        tvPersonalizedLabel: TextView,
        tvPrepTime: TextView,
        tvLeaveTime: TextView,
        tvEstimatedArrival: TextView,
        tvLastActualDuration: TextView,
        tvTimeBreakdown: TextView
    ) {
        val trip = currentTrip ?: return

        // 限定僅計算目前行程 (trip.id) 的完整紀錄
        val tripLogs = dbHelper.getTripLogsByTripId(trip.id)
        val completeLogs = tripLogs.filter { it.isComplete }

        // 1. 上次實際耗時
        if (completeLogs.isNotEmpty()) {
            val latest = completeLogs.first()
            tvLastActualDuration.visibility = View.VISIBLE
            tvLastActualDuration.text = String.format(Locale.getDefault(), "上次實際花了 %d 分鐘", latest.actualTotalMins)
        } else {
            tvLastActualDuration.visibility = View.GONE
        }

        // 2. 共用中位數與時間計算
        val effectiveValues = TimeCalculator.getEffectiveTimeValues(trip, tripLogs)
        if (effectiveValues.isPersonalized) {
            tvPersonalizedLabel.visibility = View.VISIBLE
            tvPersonalizedLabel.text = String.format(Locale.getDefault(), "依你最近 %d 次的實際紀錄", effectiveValues.sampleCount)
        } else {
            tvPersonalizedLabel.visibility = View.GONE
        }

        // 依「現在」算出下一次行程，不直接用資料庫裡的 arrivalDeadline（那是儲存當天的日期，隔天就過期）
        val now = System.currentTimeMillis()
        val nextTimes = TimeCalculator.getNextTripTimes(trip, tripLogs, now)
        val calc = nextTimes.calcResult

        // 下一次行程不在今天時，連日期一起顯示，避免看起來像今天的時間
        val nowCal = Calendar.getInstance()
        val depCal = Calendar.getInstance().apply { timeInMillis = calc.latestDepartureTime }
        val isToday = nowCal.get(Calendar.YEAR) == depCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == depCal.get(Calendar.DAY_OF_YEAR)
        val timeFormat = SimpleDateFormat(if (isToday) "HH:mm" else "MM/dd HH:mm", Locale.getDefault())

        tvMeetingName.text = trip.destinationName
        tvMeetingLocation.text = String.format(
            Locale.getDefault(),
            "目的地: %s (抵達期限: %s)",
            trip.destinationName,
            timeFormat.format(Date(nextTimes.targetArrivalMillis))
        )

        tvPrepTime.text = String.format(Locale.getDefault(), "起身時間: %s", timeFormat.format(Date(calc.startPrepTime)))
        tvLeaveTime.text = String.format(Locale.getDefault(), "出門時間: %s", timeFormat.format(Date(calc.latestDepartureTime)))
        tvEstimatedArrival.text = String.format(Locale.getDefault(), "預估抵達時間: %s", timeFormat.format(Date(calc.estimatedArrivalAtDestination)))

        view?.findViewById<TextView>(R.id.tvCountdownToDeparture)?.let { tv ->
            tv.visibility = View.VISIBLE
            tv.text = TimeCalculator.departureCountdownText(nextTimes, now)
            tv.setTextColor(ContextCompat.getColor(requireContext(),
                if (nextTimes.isBetweenDepartureAndArrival) R.color.wake_muted else R.color.wake_primary))
        }

        val rainExtra = if (trip.isRainyDay) " + 雨天${trip.rainBufferMins}m" else ""
        tvTimeBreakdown.text = String.format(
            Locale.getDefault(),
            "時間拆解: 準備 %dm | 路上 %dm | 最後一哩 %dm | 緩衝 %dm%s",
            effectiveValues.prepMins, effectiveValues.travelMins, effectiveValues.lastMileMins, trip.bufferMins, rainExtra
        )
    }
}
