# 返工倒數 Work Countdown

一個簡約嘅 Android 返工倒數 app：揀好開工收工時間，實時睇今日進度、距離收工倒數、同今日賺咗幾多錢。風格跟 [lapoxa.com](https://lapoxa.com) 淺灰白加墨色，數字用 Clash Display。

## 功能

- **兩頁導航（今日 / 月曆）**：固定底部導航列，即時切換 Page1「今日」同 Page2「月曆」，自動記住上次頁面
- **輪盤選擇時間與有效時段**：開工 / 收工 / 有效三分段共用滾輪（開工收工 0–23 時／0–59 分，有效時段 0–24 小時／0–59 分鐘），滑動吸附，即時生效，自動保存
- **今日進度與倒數**：大進度條 + 百分比（小數點後一位）+ `HH:MM:SS` 倒數計時，準確到秒
- **今日已賺（支援有效時段與自訂時薪）**：預設時薪 HK$68，支援自訂時薪（正數、小數點後最多兩位，整數 cents 持久化儲存，無浮點誤差）；喺 Page1「今日已賺」旁「改時薪」或「工作時間」右上角時薪掣即可修改並即時重算全 app（今日已賺／全日預計／副標題、範本當日人工、月曆格仔金額、當月統計、本月進度）。未開工 $0.00，收工封頂（有效 = 全更時同舊版完全一致）
- **本月進度卡**：Page1 實時顯示本月已賺（過去指派日全額 + 今日實時進度攤分）、本月已返有效時數、百分比進度條，以及剩餘返工日數／仲差金額、平均每日人工、連續返工日數與下一個返工日
- **返工月曆（Page2）**：6×7 月曆（星期一開頭）、今日高亮、已指派日子顯示顏色點同金額；支援**長按日期唔放拖動快速指派（drag-select）**、長按放手留低列表點選後備、以及短按點選／清除指派
- **返工時段範本管理**：新增／編輯／刪除班次範本（名稱、協調色點、開工／收工／有效時段，未手動改過有效時段前自動跟隨班次長度），首次開啟自動按現有設定建立「返工」種子範本；當月統計一目了然（總返工日、返工時數、有效時數、當月總人工）
- **跨夜更**：收工時間早過或等於開工會當翌日收工計
- **App 內檢查更新**：頁尾「檢查更新」彈出窗口，顯示當前／最新版本同更新說明；有新版可直接喺 app 內下載（顯示進度 %），下載完彈系統安裝確認，全程唔跳轉瀏覽器

## 更新機制

App 會查詢 GitHub Releases API 嘅最新版本：

```
GET https://api.github.com/repos/cghk-cn/work-countdown/releases/latest
```

- 用 release `tag_name`（格式 `vX.Y`）同當前 `versionName` 做數字分段比較
- 下載 asset 名固定 `work-countdown.apk`
- 發布新版：升 `versionCode` / `versionName`，build 後開 GitHub Release，tag 用 `vX.Y`（同 versionName 一致），上傳 `work-countdown.apk` 做 asset，release notes 寫更新內容

權限說明：`INTERNET` 用嚟檢查同下載更新；`REQUEST_INSTALL_PACKAGES` 用嚟喺下載完彈系統安裝確認（Android 8+ 首次要喺系統設定授權「安裝未知應用程式」）。除此之外無其他權限，無廣告、無 analytics。

## Build

原生 Kotlin，零第三方依賴（無 AndroidX）。手動 pipeline：

```sh
./build.sh
```

需要 JDK 17、Kotlin compiler、Android SDK（platform 35、build-tools 35.0.0），路徑經 `~/workspace/tools/android-build/env.sh` 提供（`ANDROID_HOME`、`KOTLIN_HOME`）。流程：邊界測試 → 字體檢查／下載 → aapt2 編譯資源 → kotlinc 編譯 → d8 dex → zipalign → apksigner 簽名，輸出 `app/build/sdk-build/apk/work-countdown.apk`（交付副本 `~/workspace/your_files/work-countdown.apk`）。

字體說明：數字字體 `app/src/main/res/font/clash_display_medium.otf` 屬 binary 檔案，唔入 git repo（已在 `.gitignore` 排除）。`./build.sh` 執行時若該檔已存在會直接使用；若唔存在會自動由 Fontshare（`https://api.fontshare.com/v2/fonts/download/clash-display`）下載並解壓 `ClashDisplay-Medium.otf` 至該路徑。離線環境亦可手動由 [Fontshare Clash Display](https://www.fontshare.com/fonts/clash-display) 下載 `ClashDisplay-Medium.otf` 放落 `app/src/main/res/font/clash_display_medium.otf`。

簽名用本地 debug keystore（`keystore/debug.keystore`，唔入 repo；`build.sh` 搵唔到會自動生成）。覆蓋安裝要同一個 keystore 簽名，唔好唔見。

- minSdk 26（Android 8.0+）、targetSdk 35
- Package：`com.lapoxa.workcountdown`
