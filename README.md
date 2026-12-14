# 準時團 OnTime｜好友互動鬧鐘改良版

以既有 Kotlin + XML 擴充，保留 package `com.example.myapplicationproject`、單 Activity／Fragment、SQLite 與原行程功能。

**好友互動是明確標示的單機展示，沒有真實跨手機連線。** 本機鬧鐘、音效、震動與挑戰有實際邏輯；裝置驗證狀況以交付測試報告為準。

## 來源與基線

- 來源：https://github.com/ZYiCZY/MyApplicationproject.git
- 原始 branch：`master`
- 原始 commit：`e751c861f49078143b9eed475257574beb38a3f8`
- 獨立資料夾淺層 clone，初始 `git status --short` 為空。
- 原始 Debug 建置與原始 1 項單元測試成功；首次離線缺少 foojay 外掛，補齊依賴後成功。
- 沒有 push、遠端 branch、PR、Issue、Fork 或雲端部署。
- 原始 AGENTS.md 與本次需求衝突部分依本次明確授權，見 CURRENT_SCOPE.md。

## 原功能與實際限制

保留目的地與抵達時間、交通方式、手動路上分鐘數、準備／路上／最後一哩、雨天緩衝、前晚清單、四階段打卡、五筆以上中位數建議、預計抵達分享預覽、出門與前晚通知。

原始程式沒有好友／群組目錄、Auth、Firestore 同步、FCM、Firebase 設定檔或 README 原提到的 firebase-backend。Places 只有預設地點及備用資料，RouteRepository 只提供估算。原先隱藏的路線頁、地圖選點、行車暫停開關及登出按鈕有未接上實際功能的部分，不宣稱已完成。本次不依賴這些假操作提供起床功能。

## 新功能與使用流程

1. 首頁起床入口與底部「好友叫醒」。
2. 本機鬧鐘可指定未來日期、時間、名稱、留言、鈴聲、震動、題型、難度及題數；提供 1 分鐘後測試與儲存確認頁。
3. 六種鈴聲含五個原創短音效與系統鬧鐘。可停止試聽，最長 5 秒，離頁停止。
4. 數學：加減、乘法／整除／優先順序、多步驟；3／5／10 題。
5. 翻牌：3／4／6 對，錯誤約 0.9 秒後翻回；單獨模式一整盤，混合模式每盤一關。
6. 顏色：依題意選字色或文字，可停用並改數學。
7. 混合：固定亂數種子安排已實作題型，排除停用的顏色題。
8. 完成後寫入成果，服務在輪詢週期內停止音訊與震動。緊急停止、逾時及中斷有獨立狀態；每個開始處理的鬧鐘最長響 10 分鐘。
9. 成果含結束時間、耗時、關卡、正確／配對、錯誤次數與留言；輕量鼓勵包含起床次數、速解達人與記憶高手。

### 單機好友展示

開啟展示 → 橙橙叫醒小葵 → 儲存邀請 → 切小葵 → 從紀錄接受。接收者可拒絕、取消未響鈴鬧鐘、管理來自另一展示身分的預先授權、成果分享與顏色題。展示資料只進新鬧鐘表，不建立假正式帳號。

關閉展示只隱藏操作，不取消已接受鬧鐘。撤回預先授權影響後續邀請，既有約定可從紀錄個別取消。本機 Demo 的身分切換不是安全帳號隔離。

## 權限、背景與日期

- Android 13+ 通知由既有 MainActivity 請求。Android 12+ 檢查精確鬧鐘。缺少任一權限保持「已接受・待排程」，開啟後回好友叫醒頁重排。
- AlarmManager.setAlarmClock、獨立 URI、不可變 PendingIntent 與資料庫交易認領，避免重複排程識別及重複觸發。
- mediaPlayback 前景服務與獨立通知頻道，全螢幕通知受 Android 版本、特殊權限及鎖屏狀態控制；未顯示時從通知開啟。
- VIBRATE 震動；WAKE_LOCK 僅在響鈴期間持有有時限 CPU 喚醒鎖。不使用無障礙或裝置管理，不限制返回鍵。
- 重啟只恢復未來已接受鬧鐘，不從 BOOT_COMPLETED 直接啟動媒體服務。重啟後需先解鎖；強制停止後需重開 App。
- 儲存 epoch milliseconds 與建立時區。換時區不改原絕對時間。重新開啟時逾期 10 分鐘以上記錯過，短暫延遲可補觸發。
- 多鬧鐘依時間排隊，一次播放一個；正常停止、緊急停止與逾時只處理對應 ID。
- 最長響鈴另以單調時鐘限制，不因手動調時而失效。系統音量、勿擾與 OEM 省電仍可能影響行為。

## 資料結構

ontime.db v4 → v5 僅新增表與索引，不刪 User、Event、Trip、TripLog。

| 表 | 欄位與用途 |
|---|---|
| WakeAlarm | id 主鍵、status、triggerAt、schemaVersion=1 JSON：雙方 ID、時區、鈴聲 ID、挑戰、同意、進度、牌面、開始與結束 |
| WakePermission | owner + peer 複合鍵，預先授權、成果分享、顏色偏好 |

新增操作在 IO；交易序列化讀改寫。每次挑戰操作存進度，種子可重建目前題目與牌面。原先破壞性 onUpgrade 已移除。v1–v3 schema 未提供，遇到不明舊版會保留資料並拒絕遷移，須組員補舊 schema，不能假稱全版本支援。

## 正式同步接入

WakeSyncGateway 是傳輸邊界，目前 LocalDemoGateway 只寫本機。正式版本須由伺服器驗證 Auth UID、好友與接收同意，加入事件版本、冪等、規則、離線同步、撤回競態與可靠接收；接收者接受後仍須本機排程，不能依賴響鈴當下網路。

尚需正式後端設定、規則／函式、測試帳號、第二台手機。沒有部署或開通付費資源。不能把 Demo 宣稱為跨手機功能。同步內建鈴聲 ID，不同步本機 URI；system 選項在不同裝置聲音可能不同。

## 建置與測試

沿用 Gradle 9.6.0、AGP 9.4.1、compileSdk／targetSdk 37、build-tools 36.0.0、JDK 25、minSdk 24。AGP 內建 Kotlin，不加 kotlin-android 外掛。

Android Studio 開啟根目錄，自行建立 local.properties 的 sdk.dir 或設定 ANDROID_HOME；見 local.properties.example。不需 Emulator。沒有真實 Routes API 實作，填入地圖金鑰不會自動變成即時路線。

```powershell
.\gradlew.bat --no-configuration-cache :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
```

依賴齊全後可加 --offline。本次曾遇到新類別增量索引問題，完整編譯可加以引號包住的 `'-Pkotlin.incremental=false'`。實機用 connectedDebugAndroidTest；逐項操作見 docs/實機測試清單.md。未實際執行不能記 PASS。

## 主要修改檔案

- wake/WakeDomain.kt：純 Kotlin 題目、配對、進度與狀態。
- wake/WakeStore.kt：SQLite／JSON、授權、傳輸介面。
- wake/WakeScheduler.kt：排程、認領、重啟與恢復。
- wake/WakeService.kt、WakeAudio.kt：響鈴、震動、停止。
- wake/WakeViewModel.kt：邀請、接受、取消、授權。
- wake/WakeScreens.kt、WakeRingFragment.kt：設定、紀錄、成果與遊戲。
- db/DatabaseHelper.kt：非破壞性 v5。
- MainActivity、HomeFragment、Manifest、原頁面配色與入口。
- res/layout/fragment_wake_*.xml、樣式、深淺配色、向量與原創 WAV。
- WakeRulesTest.kt、WakeStorageTest.kt：主機邏輯、資料庫與授權測試。
- NavigationSmokeTest.kt、WakeDeviceFlowTest.kt：裝置導覽、真實排程／鎖屏、挑戰停止、好友流程、原行程、音效與 Activity 重建。

## 後續整合

這是課堂 Debug 交付，沒有商店發布驗證。音訊、鎖屏、重啟、無障礙與不同 OEM 必須依報告實測。原有部分主執行緒 SQLite 存取未全面重構，資料量大時須另改善。請組員本機審閱差異、備份既有資料並驗證後自行決定 GitHub 整合。

ZIP 不含 .git、快取、SDK、build、個人 local.properties 或簽署金鑰。新增素材授權見 docs/音訊與素材授權.md。
