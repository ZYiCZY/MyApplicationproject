package com.example.myapplicationproject

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationManagerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import com.example.myapplicationproject.db.DatabaseHelper
import com.example.myapplicationproject.receiver.ReminderReceiver
import androidx.lifecycle.lifecycleScope
import com.example.myapplicationproject.utils.GeofenceHelper
import com.example.myapplicationproject.utils.ReminderManager
import com.example.myapplicationproject.utils.TripScheduler
import com.example.myapplicationproject.viewmodels.ProfileViewModel
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// 【準時出門助手】個人設定、預設交通方式修改、勿擾模式檢查與通知測試
class ProfileFragment : Fragment() {

    private lateinit var viewModel: ProfileViewModel
    private var defaultTransportMode: String = "機車"

    // ===== M3 定位圍欄：權限請求 =====
    private var pendingLocationAction: (() -> Unit)? = null
    private var suppressSwitchListener = false

    private val foregroundLocationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val action = pendingLocationAction
            pendingLocationAction = null
            if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
                action?.invoke()
            } else {
                Toast.makeText(requireContext(), "需要「精確位置」權限才能記錄出門與抵達", Toast.LENGTH_LONG).show()
                setAutoSwitch(GeofenceHelper.isEnabled(requireContext()))
            }
        }

    private val backgroundLocationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                finishEnableAutoCheckIn()
            } else {
                setAutoSwitch(false)
                Toast.makeText(requireContext(), "沒有選「一律允許」，App 關閉時無法自動記錄", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_profile, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        parentFragmentManager.setFragmentResultListener("map_pick_saved", viewLifecycleOwner) { _, _ ->
            renderGeofenceStatus()
        }

        viewModel = ViewModelProvider(this)[ProfileViewModel::class.java]

        val tvNickname = view.findViewById<TextView>(R.id.tvNickname)
        val tvPrepTimeSetting = view.findViewById<TextView>(R.id.tvPrepTimeSetting)
        val tvLastMileSetting = view.findViewById<TextView>(R.id.tvLastMileSetting)
        val tvTransportSetting = view.findViewById<TextView>(R.id.tvTransportSetting)

        val etNickname = view.findViewById<EditText>(R.id.etNickname)
        val etPrepTimeSetting = view.findViewById<EditText>(R.id.etPrepTimeSetting)
        val etLastMileSetting = view.findViewById<EditText>(R.id.etLastMileSetting)
        val btnSaveSettings = view.findViewById<Button>(R.id.btnSaveSettings)

        val tvNotificationDndStatus = view.findViewById<TextView>(R.id.tvNotificationDndStatus)
        val btnTestVibration = view.findViewById<Button>(R.id.btnTestVibration)
        val btnOpenSystemSettings = view.findViewById<Button>(R.id.btnOpenSystemSettings)
        val btnTestEveningReminder = view.findViewById<Button>(R.id.btnTestEveningReminder)
        val btnLogout = view.findViewById<Button>(R.id.btnLogout)

        val prefs = requireContext().getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
        val savedPrepMins = prefs.getInt("pref_default_prep_mins", 20)
        val savedLastMileMins = prefs.getInt("pref_default_last_mile_mins", 10)
        viewModel.updateDefaultPrepMins(savedPrepMins)
        viewModel.updateNickname(prefs.getString("pref_nickname", "使用者暱稱") ?: "使用者暱稱")

        tvPrepTimeSetting.text = String.format(Locale.getDefault(), "預設準備時間: %d 分鐘", savedPrepMins)
        tvLastMileSetting.text = String.format(Locale.getDefault(), "預設最後一哩 (停車步行): %d 分鐘", savedLastMileMins)

        viewModel.nickname.observe(viewLifecycleOwner) { nickname ->
            tvNickname.text = String.format(Locale.getDefault(), "暱稱: %s", nickname)
        }

        viewModel.defaultPrepMins.observe(viewLifecycleOwner) { mins ->
            tvPrepTimeSetting.text = String.format(Locale.getDefault(), "預設準備時間: %d 分鐘", mins)
        }

        // 修改預設交通方式（單純修改個人預設偏好）
        tvTransportSetting.setOnClickListener {
            val modes = arrayOf("機車", "大眾運輸", "步行", "汽車", "腳踏車")
            AlertDialog.Builder(requireContext())
                .setTitle("選擇預設個人交通方式")
                .setItems(modes) { _, which ->
                    defaultTransportMode = modes[which]
                    tvTransportSetting.text = String.format(Locale.getDefault(), "預設交通方式: %s (點擊修改)", defaultTransportMode)
                    Toast.makeText(requireContext(), "預設交通方式已更新為：$defaultTransportMode", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null)
                .show()
        }

        checkNotificationAndDndStatus(tvNotificationDndStatus)
        setupGeofenceSection(view)

        // 測試通知與震動
        btnTestVibration.setOnClickListener {
            val intent = Intent(requireContext(), ReminderReceiver::class.java).apply {
                putExtra("EXTRA_TRIP_ID", "test_vibration")
                putExtra("EXTRA_TITLE", "通知與震動測試 (準時出門助手)")
                putExtra("EXTRA_MESSAGE", "若您看到此訊息並感受到短震動，說明提醒功能正常發揮！")
            }
            requireContext().sendBroadcast(intent)
            Toast.makeText(requireContext(), "已發送測試通知！請檢查通知欄與震動", Toast.LENGTH_SHORT).show()
        }

        // 開啟系統設定
        btnOpenSystemSettings.setOnClickListener {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${requireContext().packageName}")
                }
            }
            startActivity(intent)
        }

        // 測試：1 分鐘後顯示全螢幕「現在起身」畫面 (requestCode 1998, EXTRA_IS_TEST = true，響了不重排)
        view.findViewById<Button>(R.id.btnTestDeparture).setOnClickListener {
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val trip = withContext(Dispatchers.IO) { DatabaseHelper(appContext).getTrips().firstOrNull() }
                if (trip == null) {
                    Toast.makeText(requireContext(), "請先在「今天」分頁設定行程", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                ReminderManager.scheduleReminder(
                    context = appContext,
                    tripId = trip.id,
                    title = "出門提醒（測試）",
                    message = "現在出門",
                    triggerTime = System.currentTimeMillis() + 60 * 1000L,
                    requestCode = TripScheduler.REQUEST_CODE_TEST_DEPARTURE,
                    isTest = true
                )
                Toast.makeText(requireContext(), "1 分鐘後會跳出畫面，請先按電源鍵關閉螢幕", Toast.LENGTH_LONG).show()
            }
        }
        view.findViewById<TextView>(R.id.tvFullScreenHint).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                        Uri.parse("package:${requireContext().packageName}")))
                }
            }
        }

        // 測試：1 分鐘後發送前一晚提醒按鈕 (獨立 requestCode 1999, EXTRA_IS_TEST = true)
        btnTestEveningReminder.setOnClickListener {
            val dbHelper = DatabaseHelper(requireContext())
            val trips = dbHelper.getTrips()
            if (trips.isEmpty()) {
                Toast.makeText(requireContext(), "請先在「今天」分頁設定行程", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val trip = trips.first()
            val itemsText = trip.mustBringItems.trim()
            val msg = if (itemsText.isNotBlank()) {
                String.format(Locale.getDefault(), "明天的行程：%s。記得帶：%s", trip.destinationName, itemsText.replace(",", "、"))
            } else {
                String.format(Locale.getDefault(), "明天的行程：%s", trip.destinationName)
            }

            val triggerTime = System.currentTimeMillis() + (60 * 1000L)

            val alarmManager = requireContext().getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(requireContext(), ReminderReceiver::class.java).apply {
                putExtra("EXTRA_TRIP_ID", trip.id)
                putExtra("EXTRA_TITLE", "前一晚必帶物品提醒 (測試)")
                putExtra("EXTRA_MESSAGE", msg)
                putExtra("EXTRA_IS_TEST", true)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getBroadcast(
                requireContext(),
                TripScheduler.REQUEST_CODE_TEST,
                intent,
                flags
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTime, pendingIntent)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTime, pendingIntent)
            }

            Toast.makeText(requireContext(), "已成功排程 1 分鐘後發送測試提醒！", Toast.LENGTH_LONG).show()
        }

        btnSaveSettings.setOnClickListener {
            val newNickname = etNickname.text.toString().trim()
            val newPrepMinsText = etPrepTimeSetting.text.toString().trim()
            val newLastMileText = etLastMileSetting.text.toString().trim()

            if (newNickname.isNotBlank()) {
                viewModel.updateNickname(newNickname)
                prefs.edit().putString("pref_nickname", newNickname).apply()
            }

            val editor = prefs.edit()

            if (newPrepMinsText.isNotBlank()) {
                val mins = newPrepMinsText.toIntOrNull()
                if (mins != null && mins > 0) {
                    viewModel.updateDefaultPrepMins(mins)
                    editor.putInt("pref_default_prep_mins", mins)
                    tvPrepTimeSetting.text = String.format(Locale.getDefault(), "預設準備時間: %d 分鐘", mins)
                }
            }

            if (newLastMileText.isNotBlank()) {
                val lastMile = newLastMileText.toIntOrNull()
                if (lastMile != null && lastMile > 0) {
                    editor.putInt("pref_default_last_mile_mins", lastMile)
                    tvLastMileSetting.text = String.format(Locale.getDefault(), "預設最後一哩 (停車步行): %d 分鐘", lastMile)
                }
            }

            editor.apply()
            Toast.makeText(requireContext(), "個人設定已更新！", Toast.LENGTH_SHORT).show()
        }

        btnLogout.text = "本機資料與連線說明"
        btnLogout.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("目前使用本機模式")
                .setMessage("本專案尚未接上帳號或跨手機後端，不需要登入或登出。好友身分切換僅供單機展示；行程、鬧鐘與紀錄保存在此手機。")
                .setPositiveButton("了解", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        // 從系統設定回來時，權限可能已改變
        setAutoSwitch(GeofenceHelper.isEnabled(requireContext()))
        renderGeofenceStatus()
        view?.findViewById<TextView>(R.id.tvNotificationDndStatus)?.let {
            checkNotificationAndDndStatus(it)
        }
        // Android 14 以上若沒有全螢幕通知權限，顯示說明與前往設定的入口
        view?.findViewById<TextView>(R.id.tvFullScreenHint)?.let { hint ->
            val blocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                !requireContext().getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
            hint.visibility = if (blocked) View.VISIBLE else View.GONE
        }
    }

    // ===== M3 定位圍欄自動記錄 =====

    private fun setupGeofenceSection(view: View) {
        val switch = view.findViewById<SwitchCompat>(R.id.switchAutoCheckIn)
        setAutoSwitch(GeofenceHelper.isEnabled(requireContext()))
        switch.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitchListener) return@setOnCheckedChangeListener
            if (checked) startEnableAutoCheckIn() else {
                GeofenceHelper.setEnabled(requireContext(), false)
                syncGeofencesInBackground()
                Toast.makeText(requireContext(), "已關閉自動記錄", Toast.LENGTH_SHORT).show()
            }
        }

        view.findViewById<Button>(R.id.btnSetHomeLocation).setOnClickListener {
            withForegroundLocation {
                fetchCurrentLocation { lat, lng ->
                    GeofenceHelper.setHome(requireContext(), lat, lng)
                    syncGeofencesInBackground()
                    Toast.makeText(requireContext(), "已把目前位置設為住處", Toast.LENGTH_SHORT).show()
                }
            }
        }

        view.findViewById<Button>(R.id.btnSetDestinationLocation).setOnClickListener {
            withForegroundLocation {
                fetchCurrentLocation { lat, lng ->
                    val appContext = requireContext().applicationContext
                    viewLifecycleOwner.lifecycleScope.launch {
                        val updated = withContext(Dispatchers.IO) {
                            val db = DatabaseHelper(appContext)
                            val trip = db.getTrips().firstOrNull() ?: return@withContext false
                            db.updateTripLocation(trip.id, lat, lng)
                            GeofenceHelper.sync(appContext, trip.copy(latitude = lat, longitude = lng))
                            true
                        }
                        if (!isAdded) return@launch
                        Toast.makeText(
                            requireContext(),
                            if (updated) "已把目前位置設為目的地" else "請先在「今天」分頁設定行程",
                            Toast.LENGTH_SHORT
                        ).show()
                        renderGeofenceStatus()
                    }
                }
            }
        }

        view.findViewById<Button>(R.id.btnPickHomeOnMap).setOnClickListener {
            (activity as? MainActivity)?.openDetailFragment(MapPickFragment.newInstance(MapPickFragment.MODE_HOME))
        }

        view.findViewById<Button>(R.id.btnPickDestinationOnMap).setOnClickListener {
            (activity as? MainActivity)?.openDetailFragment(MapPickFragment.newInstance(MapPickFragment.MODE_DESTINATION))
        }

        // 缺少「一律允許」時，點狀態文字前往 App 設定頁
        view.findViewById<TextView>(R.id.tvGeofenceStatus).setOnClickListener {
            if (GeofenceHelper.isEnabled(requireContext()) && !GeofenceHelper.hasBackgroundPermission(requireContext())) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${requireContext().packageName}")))
            }
        }
    }

    private fun setAutoSwitch(checked: Boolean) {
        val switch = view?.findViewById<SwitchCompat>(R.id.switchAutoCheckIn) ?: return
        suppressSwitchListener = true
        switch.isChecked = checked
        suppressSwitchListener = false
    }

    private fun withForegroundLocation(action: () -> Unit) {
        if (GeofenceHelper.hasForegroundPermission(requireContext())) {
            action()
        } else {
            pendingLocationAction = action
            foregroundLocationLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    private fun startEnableAutoCheckIn() {
        if (GeofenceHelper.getHome(requireContext()) == null) {
            setAutoSwitch(false)
            AlertDialog.Builder(requireContext())
                .setTitle("請先設定住處")
                .setMessage("人在家裡時，按「把目前位置設為住處」，再開啟自動記錄。")
                .setPositiveButton("了解", null)
                .show()
            return
        }
        withForegroundLocation {
            if (GeofenceHelper.hasBackgroundPermission(requireContext())) {
                finishEnableAutoCheckIn()
            } else {
                AlertDialog.Builder(requireContext())
                    .setTitle("需要「一律允許」位置權限")
                    .setMessage("出門時你不會打開 App，所以需要在背景偵測「離開住處」與「到達目的地附近」。\n\n下一個畫面請選「一律允許」。只在行程前後的時段記錄，座標不會上傳。")
                    .setPositiveButton("前往設定") { _, _ ->
                        backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                    .setNegativeButton("取消") { _, _ -> setAutoSwitch(false) }
                    .setCancelable(false)
                    .show()
            }
        }
    }

    private fun finishEnableAutoCheckIn() {
        GeofenceHelper.setEnabled(requireContext(), true)
        setAutoSwitch(true)
        syncGeofencesInBackground()
        Toast.makeText(requireContext(), "已開啟自動記錄出門與抵達", Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("MissingPermission") // 呼叫前已由 withForegroundLocation 確認權限
    private fun fetchCurrentLocation(onResult: (Double, Double) -> Unit) {
        if (!GeofenceHelper.hasForegroundPermission(requireContext())) return
        Toast.makeText(requireContext(), "正在取得目前位置…", Toast.LENGTH_SHORT).show()
        LocationServices.getFusedLocationProviderClient(requireContext())
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, CancellationTokenSource().token)
            .addOnSuccessListener { location ->
                if (!isAdded) return@addOnSuccessListener
                if (location == null) {
                    Toast.makeText(requireContext(), "抓不到位置，請確認手機定位已開啟後再試一次", Toast.LENGTH_LONG).show()
                } else {
                    onResult(location.latitude, location.longitude)
                    renderGeofenceStatus()
                }
            }
            .addOnFailureListener {
                if (isAdded) Toast.makeText(requireContext(), "取得位置失敗，請稍後再試", Toast.LENGTH_SHORT).show()
            }
    }

    private fun syncGeofencesInBackground() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                try { GeofenceHelper.syncFromDb(appContext) } catch (_: Exception) { }
            }
            if (isAdded) renderGeofenceStatus()
        }
    }

    private fun renderGeofenceStatus() {
        val tv = view?.findViewById<TextView>(R.id.tvGeofenceStatus) ?: return
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val trip = withContext(Dispatchers.IO) { DatabaseHelper(appContext).getTrips().firstOrNull() }
            if (!isAdded) return@launch
            val home = GeofenceHelper.getHome(appContext)
            val homeText = home?.let { String.format(Locale.US, "已設定（%.4f, %.4f）", it.first, it.second) } ?: "尚未設定"
            val destText = trip?.let {
                String.format(Locale.US, "%s（%.4f, %.4f）", it.destinationName, it.latitude, it.longitude)
            } ?: "尚未設定行程"
            val enabled = GeofenceHelper.isEnabled(appContext)
            val stateText = when {
                !enabled -> "未開啟"
                !GeofenceHelper.hasForegroundPermission(appContext) -> "已開啟，但缺少位置權限"
                !GeofenceHelper.hasBackgroundPermission(appContext) -> "已開啟，但缺少「一律允許」位置權限（點這裡前往設定）"
                home == null || trip == null -> "已開啟，但還缺住處或行程"
                else -> "已開啟，行程前後會自動記錄"
            }
            tv.text = "住處：$homeText\n目的地：$destText\n狀態：$stateText"
        }
    }

    private fun checkNotificationAndDndStatus(tvStatus: TextView) {
        val context = requireContext()
        val notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndFilter = notificationManager.currentInterruptionFilter
        val isDndActive = dndFilter != NotificationManager.INTERRUPTION_FILTER_ALL

        val notifText = if (notificationsEnabled) "已開啟" else "已關閉 (提醒受限)"
        val dndText = if (isDndActive) "已開啟 (提醒可能受靜音影響)" else "未開啟"

        tvStatus.text = String.format(Locale.getDefault(), "系統通知權限: %s\n勿擾模式狀態: %s", notifText, dndText)
    }
}
