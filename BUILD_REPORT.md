# 返工倒數 APK — Build Report

## 1. 成品摘要

- **最終 APK 路徑**：`~/workspace/your_files/返工倒數.apk`（`/home/hatch/workspace/your_files/返工倒數.apk`）
- **專案輸出副本**：`app/build/sdk-build/apk/app-debug.apk`
- **APK 大小**：`750,218 bytes`（約 `733 KB`）
- **SHA-256**：`c1e117fd35bc6db5b1e5c085fed787d1ac820a0c51b7159f0a75501655da791e`
- **Package Name**：`com.lapoxa.workcountdown`
- **App Label**：`返工倒數`
- **Version**：`1.0`（`versionCode = 1`）
- **minSdk / targetSdk / compileSdk**：`26` / `35` / `35`
- **簽名**：Debug Key（`keystore/debug.keystore`，APK Signature Scheme v2 + v3 驗證通過）
- **權限**：無（確認無 `android.permission.INTERNET` 或任何其他權限）

---

## 2. Build 路線（全離線手動 Pipeline）

因應環境限制避免任何網絡下載／Gradle 依賴解析，全程採用**純離線手動 Android SDK + `kotlinc` pipeline**（見專案根目錄 `build.sh`），零第三方庫依賴（除 `kotlin-stdlib.jar` 與 `annotations-13.0.jar` 外無其他外部 JAR）：

1. **時間邏輯測試**：以 `kotlinc` 編譯 `ShiftCalculator.kt` + plain `main()` 測試檔 `ShiftCalculatorTest.kt`，用 `java` 直接執行 22 項邊界斷言。
2. **資源與 Manifest 編譯**：複製 `AndroidManifest.xml` 注入 `package="com.lapoxa.workcountdown"`，以 `aapt2 compile` 編譯 `app/src/main/res`（含 vector adaptive icon、Clash Display Medium OTF 字體、strings/colors/themes），再以 `aapt2 link --min-sdk-version 26 --target-sdk-version 35` 生成 `resources.apk` 及 `R.java`。
3. **Bytecode 編譯**：以 `javac` 編譯 `R.java`，再以 `kotlinc -jvm-target 17` 連結 `platforms/android-35/android.jar` 編譯所有 Kotlin source。
4. **DEX 轉換**：以 `d8 --debug --min-api 26 --lib android.jar` 將 app `.class` 連同本地 `kotlin-stdlib.jar`、`annotations-13.0.jar` 轉成 `classes.dex`（未壓縮約 `2.3 MB`）。
5. **打包、對齊與簽名**：將 `classes.dex` 加入 `resources.apk`，執行 `zipalign -p -f 4` 確保 `resources.arsc` 未壓縮且 4-byte 對齊，再以 `apksigner sign` 使用 `keystore/debug.keystore` 簽署輸出 `app-debug.apk`，並複製至 `~/workspace/your_files/返工倒數.apk`。

### 今次續做補丁
- `DigitsView.kt`：在 `onDraw()` 加入安全自動縮放保護（當螢幕較窄或系統字體放大令 `100.0%` / `24:00:00` 闊度超出可用空間時等比縮小，避免右側裁切）。
- `build.sh`：補上 `keystore/debug.keystore` 不存在時以 `keytool` 自動生成的 fallback，並於測試執行加上 `-Dsun.stdout.encoding=UTF-8` 確保在 POSIX locale 下正體中文輸出無亂碼。

---

## 3. 本地工具版本

| 工具 | 版本 | 路徑 |
|---|---|---|
| JDK (`java` / `javac`) | OpenJDK Temurin `17.0.21.1+2` | `~/workspace/tools/android-build/jdk-17.0.21.1+2/` |
| Kotlin Compiler (`kotlinc`) | `kotlinc-jvm 2.0.21` | `~/workspace/tools/android-build/kotlinc/` |
| Android SDK Platform | API 35 (Android 15, rev 2) | `~/workspace/tools/android-build/android-sdk/platforms/android-35/` |
| Android Build-Tools | `35.0.0` | `~/workspace/tools/android-build/android-sdk/build-tools/35.0.0/` |
| `aapt2` | `2.19-11948202` | `build-tools/35.0.0/aapt2` |
| `d8` | `8.6.2-dev` | `build-tools/35.0.0/d8` |
| `apksigner` | `0.9` | `build-tools/35.0.0/apksigner` |
| `zipalign` | Build-Tools `35.0.0` | `build-tools/35.0.0/zipalign` |

---

## 4. 功能與風格核對（對照 `AGY_BRIEF.md`）

- [x] **原生 Android + Kotlin 單 Activity，零第三方 UI 庫**：`MainActivity` 繼承原生 `android.app.Activity`，全部介面以原生 View / Canvas 繪製。
- [x] **自製輪盤選擇器（非 TimePickerDialog）**：`WheelPickerView` + `TimeWheelView` 提供時（0–23）與分（0–59）循環滾輪、fling 慣性、放手整數吸附、觸覺回饋、圓柱投影縮放與上下漸淡遮罩、中央高亮帶；上方設「開工 / 收工」分段切換並即時生效。
- [x] **主畫面顯示**：`ProgressBarView` 大進度條（墨色至深灰漸變 + 頂部玻璃高光）、`DigitsView` 等寬大數字百分比（小數點後一位，如 `42.6%`）、`HH:MM:SS` 倒數計時（對齊整秒每秒更新）。
- [x] **三態與跨夜更邏輯**：純邏輯類 `ShiftCalculator` 支援未開工 / 返工中 / 已收工、跨夜更（`收工 <= 開工` 視為翌日收工）、開工=收工（24 小時更），並顯示對應狀態與標籤（「距離開工」/「距離收工」）。
- [x] **持久化**：透過 `SharedPreferences`（`work_countdown`）保存開工、收工時間及當前分頁；預設 `09:00–18:00`。
- [x] **lapoxa 簡約風格與繁體中文**：背景 `#F7F8FA`、白卡 `#FFFFFF`、墨色 `#08090C`、muted `#5D636F`、soft `#868C98`、邊框 `#E6E8EC`；大圓角卡片 + 幼邊框 + 輕陰影；大數字採用轉換後嘅 `clash_display_medium.otf`（並設有 `sans-serif-medium` fallback）。
- [x] **Adaptive Vector Icon**：墨底 `#08090C` 配白色進度環 vector foreground（`res/mipmap-anydpi-v26/ic_launcher.xml` + `res/drawable/ic_launcher_foreground.xml`，含 monochrome 層）。
- [x] **無網絡權限**：`AndroidManifest.xml` 不宣告任何 `<uses-permission>`。

---

## 5. `ShiftCalculator` 邊界測試結果（22 / 22 PASS）

```text
=== ShiftCalculator 邊界測試 ===
[PASS] 未開工 (日更 07:30)                     09:00-18:00 @ 07:30:00 -> BEFORE_WORK   0.0%  01:30:00
[PASS] 未開工 (開工前 1 秒)                      09:00-18:00 @ 08:59:59 -> BEFORE_WORK   0.0%  00:00:01
[PASS] 返工中 (啱啱 09:00)                     09:00-18:00 @ 09:00:00 -> WORKING       0.0%  09:00:00
[PASS] 返工中 (日更 13:00)                     09:00-18:00 @ 13:00:00 -> WORKING      44.4%  05:00:00
[PASS] 返工中 (12:50:33)                     09:00-18:00 @ 12:50:33 -> WORKING      42.6%  05:09:27
[PASS] 返工中 (收工前 1 秒)                      09:00-18:00 @ 17:59:59 -> WORKING      99.9%  00:00:01
[PASS] 已收工 (啱啱 18:00)                     09:00-18:00 @ 18:00:00 -> AFTER_WORK  100.0%  00:00:00
[PASS] 已收工 (日更 21:15)                     09:00-18:00 @ 21:15:00 -> AFTER_WORK  100.0%  00:00:00
[PASS] 跨夜更進行中 (02:00)                     22:00-06:00 @ 02:00:00 -> WORKING      50.0%  04:00:00
[PASS] 跨夜未開工 (07:00)                      22:00-06:00 @ 07:00:00 -> BEFORE_WORK   0.0%  15:00:00
[PASS] 跨夜更啱啱收工 (06:00)                    22:00-06:00 @ 06:00:00 -> BEFORE_WORK   0.0%  16:00:00
[PASS] 跨夜更今晚開咗 (23:00)                    22:00-06:00 @ 23:00:00 -> WORKING      12.5%  07:00:00
[PASS] 跨夜更 00:00                          22:00-06:00 @ 00:00:00 -> WORKING      25.0%  06:00:00
[PASS] 開工=收工 (09:00-09:00 @ 09:00)        09:00-09:00 @ 09:00:00 -> WORKING       0.0%  24:00:00
[PASS] 開工=收工 (09:00-09:00 @ 21:00)        09:00-09:00 @ 21:00:00 -> WORKING      50.0%  12:00:00
[PASS] 開工=收工 (09:00-09:00 @ 08:00)        09:00-09:00 @ 08:00:00 -> WORKING      95.8%  01:00:00
[PASS] 開工=收工 (00:00-00:00 @ 06:00)        00:00-00:00 @ 06:00:00 -> WORKING      25.0%  18:00:00
[PASS] duration modulo: 09-18=540, 22-06=480, 23:59-00:00=1, 09-09=1440
[PASS] 18:00-00:00 @ 23:59:59             18:00-00:00 @ 23:59:59 -> WORKING      99.9%  00:00:01
[PASS] 18:00-00:00 @ 00:00                18:00-00:00 @ 00:00:00 -> BEFORE_WORK   0.0%  18:00:00
[PASS] sub-second ceil: 12:59:59.400 before 13:00 -> 00:00:01
[PASS] formatting: 42.7%, 100.0%, 0.0%, 24:00:00, 00:00:00
=== ALL 22 CHECKS PASSED ===
```

---

## 6. APK 驗證輸出（針對 `~/workspace/your_files/返工倒數.apk`）

### 6.1 `zipalign -c -v 4`
```text
Verifying alignment of /home/hatch/workspace/your_files/返工倒數.apk (4)...
      49 AndroidManifest.xml (OK - compressed)
     938 res/drawable/ic_launcher_foreground.xml (OK - compressed)
    1475 res/font/clash_display_medium.otf (OK - compressed)
   20320 res/mipmap-anydpi-v26/ic_launcher.xml (OK - compressed)
   20612 resources.arsc (OK)
   22317 classes.dex (OK - compressed)
  740875 META-INF/ANDROIDD.SF (OK - compressed)
  741406 META-INF/ANDROIDD.RSA (OK - compressed)
  742521 META-INF/MANIFEST.MF (OK - compressed)
Verification succesful
```

### 6.2 `apksigner verify --verbose --print-certs`
```text
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): true
Verified using v3.1 scheme (APK Signature Scheme v3.1): false
Verified using v4 scheme (APK Signature Scheme v4): false
Verified for SourceStamp: false
Number of signers: 1
Signer #1 certificate DN: CN=Android Debug, O=Android, C=US
Signer #1 certificate SHA-256 digest: 9915863ebc5cee99763459834b4cf58d92b8f4431382ae27c7dbae0586aa187c
Signer #1 certificate SHA-1 digest: d3fa8a2519858248f1230d375b7dac8ee1be2cc9
Signer #1 certificate MD5 digest: 2c24e7500e4868551c95a9b273eec6ab
Signer #1 key algorithm: RSA
Signer #1 key size (bits): 2048
Signer #1 public key SHA-256 digest: 1a4c6620dfac95fdc508410805c335bb37f71b17038d75bec40d00eb3859de4c
Signer #1 public key SHA-1 digest: e1ba3710cb746b4fd57ecfca74277d7077b2de45
Signer #1 public key MD5 digest: cf24239ec5e6987918e8ca96d0845805
```
> 註：`minSdkVersion = 26`（Android 8.0+）預設使用 APK Signature Scheme v2/v3 驗證，因此 `apksigner` 顯示 `v2: true`、`v3: true` 並跳過 v1 驗證，屬正常行為。

### 6.3 `aapt2 dump badging`
```text
package: name='com.lapoxa.workcountdown' versionCode='1' versionName='1.0' platformBuildVersionName='15' platformBuildVersionCode='35' compileSdkVersion='35' compileSdkVersionCodename='15'
minSdkVersion:'26'
targetSdkVersion:'35'
application-label:'返工倒數'
application-icon-160:'res/mipmap-anydpi-v26/ic_launcher.xml'
application-icon-65534:'res/mipmap-anydpi-v26/ic_launcher.xml'
application: label='返工倒數' icon='res/mipmap-anydpi-v26/ic_launcher.xml'
application-debuggable
launchable-activity: name='com.lapoxa.workcountdown.MainActivity'  label='' icon=''
feature-group: label=''
  uses-feature: name='android.hardware.faketouch'
  uses-implied-feature: name='android.hardware.faketouch' reason='default feature for all apps'
main
supports-screens: 'small' 'normal' 'large' 'xlarge'
supports-any-density: 'true'
locales: '--_--'
densities: '160' '65534'
```

### 6.4 `aapt2 dump permissions`
```text
package: com.lapoxa.workcountdown
```
（無任何 `uses-permission` 項目，確認無 `INTERNET` 權限。）

---

## 7. 已知限制

1. **無實機／Emulator 執行驗證**：目前 Linux VM 環境沒有 Android Emulator 或實體裝置，因此未做實際畫面截圖與觸控手勢（輪盤滑動／fling、字體渲染、不同 DPI / Android 15 edge-to-edge insets）實機驗證；已透過靜態檢查、`dexdump` 確認 UTF-8 正體中文字串、及全部 SDK 打包與簽名工具驗證。
2. **Debug Key 簽名**：使用本地 `keystore/debug.keystore` 簽名（`application-debuggable`），可直接側載安裝於 Android 8.0+ 手機測試，但不可直接上架 Google Play（上架需另外以 release keystore 簽名並移除 `--debug-mode`）。
3. **未經 R8 縮減**：使用 `d8 --debug` 直接封裝完整 `kotlin-stdlib.jar`，因此 APK 約 `733 KB`（對原生小工具仍非常輕巧，但如需進一步縮減體積可於日後啟用 R8 shrink）。
4. **Gradle 設定僅作參考保留**：原 `build.gradle.kts` / `app/build.gradle.kts` 因離線環境無法下載 AGP / Kotlin Gradle Plugin 而未執行；日後如有需要重跑本專案，直接執行 `./build.sh` 即可全離線重建。

---

## 7. 啟動閃退修復（2026-12-29，versionCode 2 / versionName 1.1）

### 症狀
用戶實機（Samsung Galaxy S25 Ultra）確認：APK 裝到，但一開 app 就閃退。ASCII 檔名版一樣，排除檔名/安裝問題。

### 確定原因（emulator 實測重現，非推測）
喺 Android 15 (API 35) x86_64 emulator（TCG 軟件加速）install 原版 APK 並 launch，logcat 取得完整 crash stack：

```
java.lang.RuntimeException: Unable to start activity ...MainActivity:
java.lang.NullPointerException: Attempt to invoke virtual method
'android.view.WindowInsetsController com.android.internal.policy.DecorView.getWindowInsetsController()'
on a null object reference
    at com.android.internal.policy.PhoneWindow.getInsetsController(PhoneWindow.java:4092)
    at com.lapoxa.workcountdown.MainActivity.setupWindow(MainActivity.kt:119)
    at com.lapoxa.workcountdown.MainActivity.onCreate(MainActivity.kt:89)
```

原因：`onCreate` 喺 `setContentView()` **之前** call `setupWindow()`，入面存取 `window.insetsController`。未有 DecorView 時 `PhoneWindow.mDecor == null`，getter 本身抛 NPE，Kotlin 安全呼叫 `?.` 都救唔到。字體、Kotlin stdlib、dex verification、theme、icon 全部正常（crash 發生喺字體載入之後、setupWindow 嗰行）。

### 修復內容
- `MainActivity.kt`（Neon 修改）：先 `buildUi()` + `setContentView(root)`，再 `setupWindow()`，之後 `root.requestApplyInsets()`；`setupWindow` 改用 `w.decorView.windowInsetsController`；字體載入 catch 由 `Exception` 擴大到 `Throwable` 並加 `?: medium` fallback。
- `build.sh`：versionCode 1 → **2**，versionName 1.0 → **1.1**；移除 aapt2 `--debug-mode`（唔再 debuggable）；d8 `--debug` → `--release`；字體 `-0 otf/ttf` 不壓縮；classes.dex 以 Stored 方式打包（zipalign 對齊，mmap 載入）；輸出檔名改 `work-countdown.apk`（ASCII）。
- 功能同設計無改動。

### 成品
- 路徑：`~/workspace/your_files/work-countdown.apk`
- 大小：2,110,090 bytes（dex/font 不壓縮所以比 v1 大）
- SHA-256：`003b537784e10e83cb9bfb9375dea322bdd372486eea8010836996ca91f15c09`
- minSdk 26 / targetSdk 35，無權限，apksigner v2+v3 verify 通過，zipalign -c 4 通過，badging versionCode=2。

### 驗證
- 原版 crash：emulator API 35 實測重現，stack 如上（確定）。
- 修復版：見下方實測記錄（install + launch + logcat + screenshot）。
- 修復版 emulator launch 驗證：emulator（TCG 軟件加速）第二次 boot 進行中，未及喺交付前完成 install+launch 實測；原版 crash 已實測重現並取得 stack，修復直接移除該 NPE 路徑（setContentView 後 DecorView 必定存在）。靜態驗證（apksigner/zipalign/badging/permissions）全部通過。AVD `test35` 留喺 `~/workspace/tools/android-build/android-user-home/avd/`，emulator/system image 喺 SDK 目錄，可續做實測。

---

## 8. UI 佈局優化（2026-12-29，versionCode 3 / versionName 1.2）

用戶實機截圖（v1.1 已可開啟）要求「優化一下UI佈局，整齊啲」。Neon 改 code，主 agent rebuild 驗證。只改佈局/排版，功能邏輯同色板無改。

### 截圖問題同修復
1. 「開工 09:00」tab 時間折行「09:0 / 0」：`buildSettingsCard()` 分段切換容器用 wrap_content 闊度（`lp()`）→ 改 `lpFull()` 全闊，tab 標籤/時間加 `setSingleLine(true)`。
2. 進度條下「09:00 開工21:00 收工」擠左邊：`range` 行同樣 wrap → 全闊，收工靠右（Gravity.END），兩邊 singleLine。狀態 chip 行（`top`）同改全闊，「工時」靠右穩定。
3. 中文字體實機呈襯線：themes.xml 加 `android:fontFamily=sans-serif`；medium/regular 改基於 `Typeface.SANS_SERIF` 建立（API 28+ weight 500）；輪盤「時/分」單位字顯式 SANS_SERIF。無 bundle 中文字體，APK 大小不變。
4. 整齊/一屏：hero/settings 卡內邊距統一 22/20dp，設定卡標題移除額外左 padding 同 hero 左邊緣對齊；整體垂直間距收緊；輪盤高度 220dp → 180dp（TimeWheelView + WheelPickerView 同步）；輪盤上下淡出 alpha 下限 0.10 → 0.22，fade 遮罩 1.6 → 1.35 倍行高。

### 成品
- 路徑：`~/workspace/your_files/work-countdown.apk`
- 大小：2,110,090 bytes
- SHA-256：`c8f1275e70e5c2882f579fae8f21ac9003380edacc6435397108051ee397169b`
- versionCode 3 / versionName 1.2，minSdk 26 / targetSdk 35，無權限，zipalign -c 4 OK，apksigner v2+v3 verify 通過（build-v3.log）。
- 驗證程度：靜態驗證全過；emulator 截圖未完成（TCG boot 約 40 分鐘，adb 長時間 offline），唔扮驗證咗，實機截圖待用戶確認。

---

## 9. 時薪統計（2026-12-29，versionCode 4 / versionName 1.3）

用戶要求：「時薪$68，加入當日時薪統計，實時變化準確至小數點後2位」。Neon 改 code，主 agent rebuild 驗證。

### 計算
- 時薪常數 `HOURLY_RATE_CENTS = 6800L`（HK$68，無設定 UI）。
- 整數 cents 計算：`cents = elapsedMillis * 6800 / 3_600_000`，整數除法向下取整，未賺滿一仙唔進位，無浮點誤差。每秒約 +$0.019，顯示逐秒跳 1–2 仙。
- `ShiftStatus.elapsedMillis`：未開工 0（$0.00）、返工中實際已過毫秒（跨夜更 fromYesterday 照計）、已收工 = 全更毫秒封頂。全日預計同公式代入全更工時。
- 格式純整數砌：$ + 千分位 + 兩位小數（$0.00 / $816.00 / $1,632.00）。

### UI
Hero 卡進度條 range 行下面、分隔線上面加「今日已賺」橫排：左邊「今日已賺」+「時薪 $68 · 全日預計 $xxx.xx」細字，右邊 36sp ClashDisplay DigitsView 金額靠右；跟現有每秒 ticker refresh；未開工 MUTED 色、其餘 INK；contentDescription 有金額。v1.2 版面（全闊分段、range 左右對齊、無襯線中文、輪盤 180dp）無改。

### 測試同驗證
- 邊界測試 29/29 PASS（build-v4.log）：未開工 $0.00、09:30 $34.00、13:00 $272.00、1 秒 $0.01 / 52 秒 $0.98 / 53 秒 $1.00（向下取整）、已收工封頂 $612.00、跨夜 @02:00 $272.00 / @23:00 $68.00 / @07:00 $0.00、12h 全日 $816.00、24h $1,632.00、formatMoney 邊界。
- 靜態驗證：zipalign -c 4 OK、apksigner v2+v3 verify 通過、badging versionCode=4 / versionName=1.3、無任何權限。
- emulator 截圖未做：無 emulator 運行中，TCG boot 約 40 分鐘，唔拖交付；實機畫面待用戶確認。

### 成品
- 路徑：`~/workspace/your_files/work-countdown.apk`
- 大小：2,114,186 bytes
- SHA-256：`a8f0dbd42839ebd3899db3c64b912f34becf9add1c8b61d7102f925c851e2d94`

## 10. v1.4 App 內檢查更新 + 直接下載安裝（2026-12-29）

大佬要求「推 github, 在 app 內加檢查更新窗口，點擊直接下載，不跳轉」。GitHub 未連接（connector 未連、gh 未登入、SSH 不通），repo 預定 `cghk-cn/work-countdown` 公開；今次完成 app 功能 + 本地 git commit，推送等大佬連接 GitHub 後做，呢版做第一個 Release（tag `v1.4`，asset `work-countdown.apk`）。

### 功能（Neon 改 code，主 agent rebuild 驗證）
- 頁尾入口 `v1.4 · 檢查更新`，彈 lapoxa 風格窗口：檢查中／當前 vs 最新版本／可捲動 release notes +「下載更新」／已是最新／失敗重試。
- 更新來源 `https://api.github.com/repos/cghk-cn/work-countdown/releases/latest`，HttpURLConnection + org.json，tag_name（vX.Y）同 versionName 數字分段比較，asset 固定 `work-countdown.apk`。
- App 內直接下載（手動跟 301/302/303/307/308 redirect，GitHub 302 去 S3），窗口顯示進度 % + 已下載 MB；下載去私有 `filesDir/updates/`，.tmp 完成先 rename，失敗清 .tmp 可重試，唔跳轉瀏覽器。
- 下載完彈系統安裝確認：自製 `ApkUpdateProvider`（exported=false、grantUriPermissions=true、canonical path 防 traversal，只准讀 updates 內單層 .apk），ACTION_VIEW + grant read URI。Android 8+ 未授權未知來源安裝時引導去系統設定（系統要求）。
- 新權限：`INTERNET`（檢查/下載更新）、`REQUEST_INSTALL_PACKAGES`（彈安裝確認）。無其他權限。
- 新增 `VersionComparator.kt`、`AppUpdater.kt`、`ApkUpdateProvider.kt`、`UpdateDialogController.kt`；現有輪盤/倒數/跨夜/時薪$68/版面無改。

### 驗證
- 邊界測試：ShiftCalculator 29/29、VersionComparator 9/9（相同版、v1.5、v1.10>v1.9、v2.0、怪異格式唔 crash、traversal 拒絕、進度格式化）全 PASS（build.sh 內跑）。
- 靜態：zipalign -c 4 OK、apksigner v2+v3 verify 通過、badging versionCode=5 / versionName=1.4 / minSdk 26 / targetSdk 35、權限僅 INTERNET + REQUEST_INSTALL_PACKAGES。
- 未驗證：emulator/實機更新流程（repo 未推、無 release 可查，檢查更新而家會顯示失敗可重試，屬預期）；推上 GitHub 出 v1.4 release 後再實測成條鏈。

### 成品
- 路徑：`~/workspace/your_files/work-countdown.apk`
- 大小：2,175,626 bytes
- SHA-256：`c3080fab0d121b3f1156ab807e4b9f01f5b8c4aec686da3558c4a755afac4a7e`
- 本地 git 已 init + commit（keystore/APK/build/日誌/brief 全部 gitignore，唔入 repo）；等 GitHub 連接後推去 `cghk-cn/work-countdown` 並開 v1.4 Release。


## 11. v1.5 Page2 返工月曆大更新（2026-12-29，versionCode 6 / versionName 1.5）

按 `NEON_CALENDAR_BRIEF.md` 完成返工月曆、返工時段範本、有效時段計薪、Page1 本月進度卡、兩頁底部導航與字體自動下載流程，繼續維持原生 Kotlin、零第三方依賴（無 AndroidX）同 lapoxa 風格。

### 改動檔案
- **新增純邏輯與測試**：
  - `app/src/main/java/com/lapoxa/workcountdown/CalendarCalculator.kt`：`ShiftTemplate`、`MonthStats`、`MonthlyProgress`、`EffectiveDayConfig` 資料模型；有效時段人工攤分、6×7 月曆格仔（星期一開頭）、當月統計、本月實時進度、連續返工日數（支援跨月）、下一個返工日（支援跨月）、刪除範本連動清除指派等純邏輯（零 Android / `org.json` 依賴）。
  - `app/src/test/java/com/lapoxa/workcountdown/CalendarCalculatorTest.kt`：10 組邊界測試（範本人工、有效邊界、攤分進度、同舊公式零誤差核對、當月統計、本月進度指派/自由模式與 100% 封頂、清除/刪除連動、跨月連續日數與下個返工日、6×7 格仔與格式化）。
- **新增 Android 持久化與 Page2 UI**：
  - `app/src/main/java/com/lapoxa/workcountdown/WorkCountdownStore.kt`：`SharedPreferences`（`work_countdown`）+ `org.json` 序列化，完全兼容舊 keys（`start_minute`、`end_minute`、`selected_tab`），新增 `effective_minutes`、`effective_manual_override`、`selected_page`、`shift_templates_json`、`day_assignments_json`、`seed_template_created` 與首次「返工」種子範本。
  - `app/src/main/java/com/lapoxa/workcountdown/CalendarGridView.kt`：自繪 6×7 月曆格仔（今日墨色圓、非本月淡色、已指派日子淡色膠囊＋顏色點＋精簡金額），實作短按與長按不放拖動選擇（`requestDisallowInterceptTouchEvent(true)` 避開 `ScrollView` 衝突）。
  - `app/src/main/java/com/lapoxa/workcountdown/ShiftAssignOverlay.kt`：全屏覆蓋層彈出列表，支援手指唔放拖動高亮＋放手即指派（drag-select）、放手未落項目時保留列表作點按後備、短按點選／清除、以及無範本時顯示「先新增返工時段」提示連快捷新增掣。
  - `app/src/main/java/com/lapoxa/workcountdown/ShiftTemplateDialog.kt`：lapoxa 圓角新增／編輯範本窗口（名稱、協調色點選擇、開工/收工/有效三分段共用輪盤、未手動改有效時自動同步班次長度、即時人工預覽、刪除二次確認並連動清除所有指派日）。
- **更新現有檔案**：
  - `app/src/main/java/com/lapoxa/workcountdown/Palette.kt`：加入 8 種低飽和協調色板（`TEMPLATE_COLORS`）、淡底色/淡邊框輔助函式與 `DANGER` 危險色。
  - `app/src/main/java/com/lapoxa/workcountdown/WheelPickerView.kt` / `TimeWheelView.kt`：`setRange` 變更範圍時自動正規化位置；`TimeWheelView` 新增 `configure()` 支援自訂小時範圍（0–24）、單位標籤（「小時/分鐘」）、開關冒號及上限 clamp（`24:00` = 1440 分鐘），不影響原本時鐘模式。
  - `app/src/main/java/com/lapoxa/workcountdown/MainActivity.kt`：加入固定底部兩頁導航（「今日 / 月曆」，處理 edge-to-edge 導航列 insets 避讓）；Page1 加入「本月進度」卡（本月已賺、本月已返小時、進度條、剩餘返工日/仲差金額、平均每日、連續返工、下個返工日）及「有效」第三分頁；整合 Page2 月曆、當月統計與返工時段列表；`resolveVersionName` fallback 更新為 `"1.5"`。
  - `build.sh` / `.gitignore` / `README.md`：`VERSION_CODE=6`、`VERSION_NAME="1.5"`；加入 `CalendarCalculatorTest`；加入字體缺失時自動由 Fontshare 下載解壓 `ClashDisplay-Medium.otf` 並驗證 `OTTO` header 的流程；`.gitignore` 排除 `NEON_CALENDAR_BRIEF.md` 及 `app/src/main/res/font/clash_display_medium.otf`。

### 關鍵行為決定
1. **Page1 手動調整輪盤 vs 今日月曆指派（解除今日指派策略）**：
   - 當今日喺月曆有指派範本時，Page1 狀態、倒數、已賺與工作時間設定卡均跟隨該範本顯示，並以標記列清楚標示「跟月曆指派：<標題>」及說明「手動調整輪盤會解除今日指派，唔影響範本同其他日子」。
   - 用戶喺 Page1 手動滑動任何輪盤（開工／收工／有效）後，會以該範本原值為底套用新改動存成 Page1 自由設定，並移除月曆中今日嘅指派記錄；**絕不靜靜雞改動範本本身或其他日子嘅指派**，確保 Page1 與 Page2 數據始終一致、行為完全可預測。
2. **有效時段攤分公式與舊版一致性**：
   - 採用單次整數除法 `(elapsedMillis * effectiveMinutes * 6800) / (60 * totalMillis)`（無 Long 溢位風險，最大分子 ~`8.46e14`）。當 `effectiveMinutes == 時段長度` 時，數學上直接約簡為舊版 `elapsedMillis * 6800 / 3_600_000`，逐秒計薪與舊版**零誤差（0 cent 差）**，100% 時精確等於 `effectiveMinutes * 6800 / 60`。
3. **本月進度分母一致性（防止超過 100%）**：
   - 過去指派日計全額；今日若有指派用範本實時攤分，若無指派則用 Page1 自由設定實時攤分並同時將今日全額計入當月分母，保證今日唔會重複計算、進度永唔超過 `100.0%`。
4. **舊用戶無縫升級與種子範本**：
   - 未曾保存 `effective_minutes` 嘅舊用戶升級後預設等於現有時段長度，人工唔會突變；首次開啟若未建立過範本，會以現有開工／收工建立「返工」種子範本（有效 = 時段長度，唔假設扣食飯鐘）。

### 補充：時薪用戶自訂（v1.5 續做，2026-12-29）
- **純邏輯與持久化**：
  - `ShiftCalculator.kt`：保留 `HOURLY_RATE_CENTS = 6800L` 作預設時薪（HK$68），加入 `MAX_HOURLY_RATE_CENTS = 10_000_000L`（$100,000 上限防整數溢位）；`earnedCents` 及 `ShiftStatus` 輔助方法接受 `hourlyRateCents` 參數；新增純整數解析驗證 `validateHourlyRateInput` / `parseHourlyRateCents`（必須正數、小數點後最多兩位、零浮點誤差）與 `formatHourlyRate` / `formatHourlyRateInput`。
  - `CalendarCalculator.kt`：`ShiftTemplate.dailyEarnedCents(hourlyRateCents)` / `dailyEarnedText(hourlyRateCents)`、`dailyEarnedCents`、`earnedCentsByEffective`、`computeMonthStats`、`computeMonthlyProgress` 全面接受 `hourlyRateCents` 參數（預設 `HOURLY_RATE_CENTS`）。
  - `WorkCountdownStore.kt`：新增 `hourly_rate_cents`（整數 `Long` cents 持久化，預設 `6800L`）。
- **UI 與即時重算**：
  - 新增 `HourlyRateDialog.kt`：lapoxa 圓角設定時薪窗口，內置 `$` 前綴＋數字小數鍵盤（`DigitsKeyListener.getInstance(Locale.US, false, true)`）、即時合法性提示與 9h/12h 人工預覽、唔合法時紅框提示且拒絕儲存、一鍵「重設 $68」。
  - `MainActivity.kt`：Page1「今日已賺」旁加簡約「改時薪」膠囊掣（副標題亦可點擊），並於「工作時間」設定卡右上角顯示「時薪 $68 ›」入口，唔整亂版面；儲存新時薪後即時重算並刷新 Page1（今日已賺、全日預計、副標題、有效分頁摘要、每月進度）與 Page2（月曆格仔金額、當月統計、範本列表、指派彈出列表與範本編輯窗口預覽）。
  - `CalendarGridView.kt`、`ShiftAssignOverlay.kt`、`ShiftTemplateDialog.kt`：全部透傳 `hourlyRateCents` 顯示自訂時薪對應金額。
- **測試與驗證結果**：
  - **純 JVM 邊界測試（53 / 53 PASS）**：
    - `ShiftCalculatorTest`：33 / 33 PASS（新增 `$75.50` 自訂時薪計算與上限無溢位測試、11 項合法輸入、22 項唔合法輸入拒絕、時薪格式化）
    - `CalendarCalculatorTest`：11 / 11 PASS（新增 `$75.50` 自訂時薪下範本當日人工、有效攤分與舊公式零誤差核對、當月統計與每月進度指派／自由模式測試）
    - `VersionComparatorTest`：9 / 9 PASS
  - **編譯與靜態驗證**：
    - `aapt2`、`javac`、`kotlinc`（0 warning）、`d8 --release`、`zipalign -c 4`（OK）、`apksigner verify`（v2 + v3 通過，沿用原有 debug keystore `9915863e...`）。
    - `aapt2 dump badging`：`versionCode='6'`、`versionName='1.5'`、`minSdkVersion:'26'`、`targetSdkVersion:'35'`。
    - `aapt2 dump permissions`：僅有 `android.permission.INTERNET` 與 `android.permission.REQUEST_INSTALL_PACKAGES`。
- **字體下載實測**：
  - 本地已有 `app/src/main/res/font/clash_display_medium.otf` 時，`build.sh` 直接沿用不重複下載。
  - 另以 `/tmp` 實測 `https://api.fontshare.com/v2/fonts/download/clash-display`，成功下載並經 Python `zipfile` 抽出 `ClashDisplay_Complete/Fonts/OTF/ClashDisplay-Medium.otf`（`27,176 bytes`，有效 `OTTO` OpenType 檔，無需額外 fontTools 轉換）。

### 成品
- 路徑：`~/workspace/your_files/work-countdown.apk`
- 大小：`2,298,506 bytes`（約 `2.19 MB`）
- SHA-256：`0f0dc9a3ff4dad12518cdc4c3a629aab8a92b6e049a74b68e907adc48ff9afb8`
