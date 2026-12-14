# 準時團 OnTime 改良版：後續開發規則

本版本依 2026-11-27 使用者明確需求，擴充好友互動鬧鐘與起床挑戰。完整範圍見 CURRENT_SCOPE.md 與 README.md。
原來源的 AGENTS.md 保存在 docs/AGENTS.original.md 作歷史參考，不是本版本有效的產品限制；不要依舊檔刪除本次新增功能。

- 保留 Kotlin + XML、單 Activity／Fragment、既有 package、行程／打卡功能及非破壞性資料遷移。
- 沿用既有 Gradle／SDK／AGP 版本，沒有明確需求不要任意升級或換架構。
- 好友流程目前是單機展示；不能宣稱真實跨手機、Firebase 或 Google Routes API 已完成。
- 新增資料庫與網路操作不得阻塞主執行緒；進度與鬧鐘生命週期必須落地並避免重複觸發。
- 正常完成、緊急停止、逾時與中斷分開記錄，維持可用的緊急停止與響鈴時限。
- 未測項目必須標示待測，不製造實機截圖或測試通過結果。
- 沒有使用者明確授權不得 push、修改遠端、建立 PR／Issue／Fork、部署後端或開通費用資源。
- 不安裝 Emulator、不刪除其他專案、不清除手機資料；簽章不同時不可自動解除安裝。
- 交付排除快取、build、SDK、.git、個人設定與簽署金鑰，保留 APK 與重建所需資源。
- 重要變更應執行 assembleDebug、testDebugUnitTest 與 lintDebug；手機可用後另跑 connectedDebugAndroidTest 與實際鎖屏測試。
