# 日出日落進度小工具

Android 主畫面小工具：用一條進度條顯示「白晝（日出 → 日落）」或「夜晚（日落 → 日出）」已經走了多少，並即時倒數到下一次日落／日出。

## 功能

- **主畫面小工具**（4×1 精簡版，拉高到約 4×2 會自動切換成大版面）
  - 漸層進度條：清晨橘 → 正午金 → 黃昏珊瑚；夜晚為藍紫色，標記會從太陽變成月亮
  - 進度條上的細刻度是太陽正中（夜晚則是午夜／太陽下中天）
  - 倒數每秒跳動（由桌面自行更新，不耗電）
  - 進度條約每 5 分鐘重畫，並在日出、日落那一刻切換
  - 極圈地區支援極晝／極夜
- **App 畫面**：大型進度條、今天的日出／日落／太陽正中／日長（與昨天比較）／民用曙暮光／太陽高度角／明天日出，以及位置設定
- **可調整時間軸頭尾**：開始／結束可各自選日出日落、民用／航海／天文曙暮光或固定時刻，並加減偏移分鐘（例如「日出前 30 分 → 日落後 30 分」、「06:00 → 18:00」），也有一鍵「全天 00:00 → 23:59」。只有進度條（與百分比）跟著設定走，標題、倒數、日出日落時間與日夜樣式都維持原樣、依實際太陽顯示。
- 完全離線計算（NOAA 太陽位置演算法），不需要網路，也不依賴 Google Play 服務

## 安裝到手機

1. 手機開啟「開發人員選項」→「USB 偵錯」，用 USB 接上電腦。
2. 在專案資料夾執行：

   ```bash
   ./gradlew installDebug
   ```

   或用 Android Studio 開啟此資料夾後按 ▶ Run。
3. 也可以只產生 APK（`./gradlew assembleDebug`），把 `app/build/outputs/apk/debug/app-debug.apk` 傳到手機上安裝。

## 使用

1. 打開「日出日落」App，允許「大概位置」權限（或手動輸入經緯度）。
2. 按「加入主畫面小工具」，或在主畫面長按空白處 → 小工具 → 「日出日落進度」。
3. 點小工具會打開 App。換到其他城市時，打開 App 一次位置就會自動更新。

## 建置環境

- Android Gradle Plugin 9.5.3（內建 Kotlin）、Gradle 9.6.0、JDK 17 以上
- compileSdk 37、targetSdk 36，minSdk 26（Android 8.0）
- 單元測試：`./gradlew testDebugUnitTest`

## 自動打包與發布（GitHub Actions）

`.github/workflows/release.yml`：

- **推送 tag**（例如 `git tag v1.0.2 && git push Sunrise v1.0.2`）→ 跑單元測試、打包 APK，建立同名 GitHub Release 並附上 APK。版本號取自 tag（`v1.0.2` → versionName `1.0.2`、versionCode `10002`）。
- **推送到 `main`／`master`** → 只跑測試並打包，APK 放在該次 Actions 執行的 Artifacts，不發布 Release。

第一次使用前，在 GitHub 專案的 **Settings → Secrets and variables → Actions** 新增四個 secret：

| 名稱 | 內容 |
|---|---|
| `KEYSTORE_BASE64` | release 金鑰檔的 base64 內容 |
| `KEYSTORE_PASSWORD` | 金鑰庫密碼 |
| `KEY_ALIAS` | 金鑰別名 |
| `KEY_PASSWORD` | 金鑰密碼 |

沒有設定時仍會發布，但改用 debug 簽署；每次簽章不同，手機上必須先解除安裝舊版才能安裝新版。

本機也可以用同一把金鑰打包已簽署的 release：

```bash
SIGNING_KEYSTORE_PATH=路徑/sunwidget-release.jks SIGNING_STORE_PASSWORD=... SIGNING_KEY_ALIAS=sunwidget SIGNING_KEY_PASSWORD=... ./gradlew assembleRelease
```
