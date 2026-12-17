# 給 Gemini agent 的分步指令（照順序一則一則貼）

使用前：
1. 先把專案用 Git 存一個版本（VCS > Enable Version Control，然後 Commit）。
   每完成一步、能編譯、能跑，就 Commit 一次。Gemini 改壞了可以直接退回。
2. 把 `AGENTS.md` 放到專案根目錄。
3. **每一步開一個新的對話**（舊對話太長，Gemini 會忘記前面的規則、開始亂改）。
4. 每一步做完自己在模擬器上測一下，OK 才進下一步。

---

## 步驟 0：先讓它讀懂規則（不改程式）

```
請先完整閱讀專案根目錄的 AGENTS.md，再瀏覽整個 app/src/main 的程式碼。
不要修改任何檔案。請回答：
1. 目前程式碼裡有哪些功能屬於 AGENTS.md 的 Won't（禁止）清單？列出檔案名稱。
2. Must 的 M1–M5 各自目前完成到什麼程度？缺什麼？
3. 你建議的清理與實作順序。
```

看它的回答對不對，對了再往下。

## 步驟 1：刪除偏離需求的功能

```
依照 AGENTS.md 第 2 節的 Won't 清單，移除以下功能，其餘不要動：
- 罰款／約定帳本／申訴：models/Penalty.kt（Penalty、Appeal、EventChangeLog）、
  Event 裡的 penalty 欄位、DatabaseHelper 中相關的表與函式、RecordsFragment 中顯示懲罰的部分
- 群組／邀請碼：GroupsFragment、GroupsAdapter、Group、EventParticipant、
  FirebaseRepository、firebase-backend 資料夾
- ReminderManager 裡的「未抵達加強提醒（最多 3 次）」
- DatabaseHelper 的 demo 假資料
底部選單改成三個分頁：「今天」「紀錄」「設定」。
DATABASE_VERSION 加 1，onUpgrade 直接重建資料表即可。
改完請 Build > Make Project，修到沒有錯誤再回報。
```

> 這步改動多，如果 Gemini 說超過 3 個檔案要先列計畫，就讓它列，然後回「照計畫做」。

## 步驟 2：修好基礎問題（權限、金鑰、Fragment）

```
請修以下三個問題，不要加新功能：
1. MainActivity 啟動時，Android 13 以上要在執行時請求 POST_NOTIFICATIONS 權限，
   拒絕時顯示一段說明文字（為什麼需要通知），不能閃退。
2. AndroidManifest.xml 的 API 金鑰改成 ${MAPS_API_KEY}，
   在 app/build.gradle.kts 從 local.properties 讀 MAPS_API_KEY 放進 manifestPlaceholders，
   讀不到時給空字串。
3. MainActivity 的 FragmentStateAdapter 不要把 Fragment 實例存在 list 裡，
   改成在 createFragment(position) 中用 when 每次 new 一個。
完成後編譯通過再回報。
```

## 步驟 3：M1＋M2 行程設定與三段倒推

```
實作 AGENTS.md 的 M1 和 M2。
- 「今天」分頁：輸入目的地名稱、抵達時間（TimePicker）、交通方式（預設機車）。
- 使用 utils/TimeCalculator.calculateTripTimes 計算，
  畫面分三段顯示「準備 X 分｜路上 Y 分｜最後一哩 Z 分」，
  以及「起身時間」「出門時間」。
- 預設值：準備 20 分、路上由使用者輸入、最後一哩 10 分，這三個值都可在「設定」修改。
- 若資料庫有 5 筆以上完整紀錄，用 calculatePersonalizedSuggestion 的中位數取代預設，
  並在畫面上標示「依你最近 N 次的實際紀錄」。
- RouteRepository 裡寫死的分鐘數與「Google Routes API」字樣全部移除，不准顯示假資料來源。
- 預設地點改為嘉義（例如嘉義大學蘭潭校區），不要用台北。
完成後編譯通過，並告訴我怎麼在模擬器上測。
```

## 步驟 4：M5＋M4 兩次提醒（前一晚 + 現在起身）

```
實作 AGENTS.md 的 M5 和 M4，每個行程只排程這兩個提醒：
1. 前一晚 21:00：「明天要帶：安全帽、學生證、…」（必帶清單最多 3 項，在行程設定頁輸入）。
2. 出門時間：全螢幕「現在起身」畫面
   - 新增 WakeUpActivity，透過 NotificationCompat 的 setFullScreenIntent 開啟
   - Manifest 加 USE_FULL_SCREEN_INTENT 權限；WakeUpActivity 設 showWhenLocked、turnScreenOn
   - 文字是動作句：「現在起身，拿 {必帶清單第一項}」
   - 需要「滑動確認」才能關閉（可用 SeekBar 拉到底）；提供「延後 5 分鐘」按鈕，只能按一次
   - 使用獨立的通知頻道 wake_up_channel，重要性 HIGH
精確鬧鐘排程前檢查 canScheduleExactAlarms()，不行就引導使用者到設定頁開啟。
完成後告訴我怎麼在模擬器上把時間設在 2 分鐘後來測試。
```

## 步驟 5：M3 自動記錄實際耗時（Geofencing）

```
實作 AGENTS.md 的 M3。
- 「設定」分頁可以設定「住處」與「目的地」座標（先用目前 GPS 位置一鍵設定即可）。
- 用 play-services-location 的 GeofencingClient 建立兩個半徑 100 公尺的圍欄。
- 新增 GeofenceBroadcastReceiver：離開住處時記錄 leaveTime，進入目的地時記錄 arriveTime，
  寫入 TripLog（actualTravelMins = 抵達 − 離開）。
- 權限分兩步：先請求 ACCESS_FINE_LOCATION，同意後再說明並請求 ACCESS_BACKGROUND_LOCATION。
  拒絕時 App 仍可用，只是改成手動輸入。
- 「紀錄」分頁列出每次的實際耗時，只顯示中性數字，不要出現「遲到」「失敗」等負面字眼。
完成後告訴我怎麼在模擬器用 Extended Controls > Location 模擬移動來測試。
```

## 步驟 6 以後：Should 功能

Must 全部測過、Commit 之後，再用同樣格式請它做 S1（預計抵達通知）、S2（雨天）。

---

## 出錯時的萬用指令

**編譯錯誤：**
```
編譯失敗，錯誤訊息如下：
（把 Build 視窗的紅字完整貼上）
只修這個錯誤，不要改其他功能，不要升級任何套件版本。修完再編譯一次確認。
```

**App 閃退：**
```
App 在（做了什麼操作）時閃退，Logcat 錯誤如下：
（貼上 Logcat 中 FATAL EXCEPTION 開始的那一段）
請找出原因並只修這個問題。
```

**它開始亂加功能 / 改壞東西：**
1. 不要叫它「改回來」——直接用 Git 退回上一個 Commit（Git > Rollback）。
2. 開新對話，把指令拆得更小再試一次。
3. 加一句：「請重新閱讀 AGENTS.md 第 2 節和第 4 節，只做我說的這一件事。」
