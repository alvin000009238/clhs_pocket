# CLHS Pocket 全面效能優化最終報告

> 分支：`clhs_pocket_performance_optimization`（起點：`859c84ba` → 最終優化代碼：`96bc173a` / 完整紀錄：`28addcad`）  
> 報告日期：2026-12-06  
> 相關文件：[優化實驗日誌（optimization-log.md）](optimization-log.md)

---

## 1. 初始 Baseline 與測試環境

### 1.1 硬體與軟體測試環境
| 項目 | 規格 / 版本 |
| --- | --- |
| 作業系統 | Microsoft Windows 11 Home `10.0.26300` (Build `26300`, amd64) |
| CPU / RAM | 12th Gen Intel(R) Core(TM) i7-12700H（14 核 / 20 執行緒）/ 31.63 GiB |
| JDK | OpenJDK `25.0.3`（JetBrains Runtime `C:\Program Files\Android\Android Studio1\jbr`） |
| 建置工具鏈 | Gradle `9.8.2`、AGP `9.4.1`、Kotlin `2.4.21`、KSP `2.3.12`、Protobuf Plugin `0.10.0` |
| Android 設定 | `compileSdk = 37`、`targetSdk = 37`、`minSdk = 29`、Compose BOM `2026.09.00`、Room `2.8.5` |
| 實體裝置（僅初始基準） | Samsung `SM-S9260`（Android 17 / API 37，`com.clhs.score.demo`）— **註：使用者於 H1 階段（14:45）指示後續跳過 `SM-S9260` 實機驗證** |

### 1.2 初始 Baseline（`859c84ba` / 基準框架提交 `4cc23423`）
- **建置時間（N=3，預熱 Daemon，無 Build Cache / 平行 / 預設 `-Xmx2048m`）**：
  - Configuration (CC Miss / Hit)：**`2.739 s`** / **`1.340 s`**
  - Clean `:app:assembleDemoDebug`：**`114.532 s`**（StdDev `2.734 s`）
  - Clean `:app:assembleProductionRelease`（`-x validateSigningProductionRelease`）：**`239.158 s`**（StdDev `1.745 s`）
  - Incremental Kotlin（`DeveloperSettingsScreen.kt` → `:app:assembleDemoDebug`）：**`11.286 s`**（StdDev `1.203 s`）
- **產物體積（`productionRelease` unsigned）**：
  - APK 總體積：**`13,016,854 B`（12.41 MiB）**｜預估下載體積：**`8,058,975 B`（7.69 MiB）**
  - DEX 總體積：**`9,157,496 B`**（`classes.dex` `3,209,236 B` + `classes2.dex` `5,948,260 B`，共 `9,052` 類別、`41,849` 定義方法）
  - `res/font/huninn_regular.ttf`（`res/4G.ttf`）：**`4,568,880 B` raw / `2,742,021 B` comp**（單檔佔預估下載體積 34.0%）
- **Compose 編譯器指標（`productionRelease`）**：
  - `468` 個類別：`markedStable = 0`、`inferredStable = 275`（58.8%）、`inferredUnstable = 106`、`inferredUncertain (runtime) = 87`（合計非穩定 `193` 類）
  - `knownUnstableArguments = 221`、`unknownStableArguments = 760`（合計 `981` 個非已知穩定參數）
- **實體機 Macrobenchmark（僅初始基線 `SM-S9260`, N=5）**：
  - Cold Startup：TTID Median **`244.85 ms`**（P95 `268.17 ms`）、TTFD Median **`424.84 ms`**（P95 `479.66 ms`）
  - Warm Startup：TTID **`66.34 ms`**、TTFD **`95.84 ms`**｜Hot Startup：TTID **`52.92 ms`**
  - `topLevelNavigationAndScheduleScroll`（12,603 幀）：`frameDurationCpuMs` P50 `5.551 ms` / P95 `8.543 ms`；`frameOverrunMs` P50 **`+1.528 ms`** / P95 **`+3.118 ms`** / P99 **`+10.171 ms`** / Max **`+49.200 ms`**

---

## 2. 評測方法與可重現執行指令

所有腳本與基準測試皆保留於版本控制中（均由 `android/` 執行，須設定 `$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio1\jbr'`）：

1. **Gradle 建置時間**（[`android/scripts/bench_build.py`](../../android/scripts/bench_build.py)）：
   ```powershell
   python scripts/bench_build.py --scenario config --runs 3 --out build/final-build-config.json
   python scripts/bench_build.py --scenario clean-demo --runs 3 --out build/final-build-demo.json
   python scripts/bench_build.py --scenario clean-release --runs 3 --out build/final-build-release.json
   python scripts/bench_build.py --scenario clean-release --runs 1 --extra-args "--no-build-cache" --out build/final-build-release-nocache.json
   python scripts/bench_build.py --scenario incremental --runs 3 --out build/final-build-incremental.json
   ```
2. **APK / DEX / 資源體積剖析**（[`android/scripts/inspect_apk_size.py`](../../android/scripts/inspect_apk_size.py)）：
   ```powershell
   .\gradlew.bat :app:assembleDemoDebug :app:assembleProductionDebug :app:assembleProductionRelease -x validateSigningProductionRelease
   python scripts/inspect_apk_size.py --all-variants --out build/final-apk-size.json
   ```
3. **Compose 編譯器穩定性指標**（[`android/scripts/summarize_compose_metrics.py`](../../android/scripts/summarize_compose_metrics.py)，預設關閉之 opt-in 屬性 `-PenableComposeCompilerMetrics=true`）：
   ```powershell
   .\gradlew.bat :app:compileProductionReleaseKotlin --rerun -PenableComposeCompilerMetrics=true
   python scripts/summarize_compose_metrics.py --out build/final-compose-metrics.json
   ```
4. **JVM 熱路徑微基準**（[`HotPathMicrobenchmarkTest.kt`](../../android/app/src/test/java/com/clhs/score/microbench/HotPathMicrobenchmarkTest.kt)，預設由 `-PenableMicrobenchmarks` 隔離於日常測試之外；每項至少 500 ms 暖機 + `@Volatile` blackhole + 40 批次採樣輸出 Median / P90 / P95 / P99 / StdDev / Ops/s）：
   ```powershell
   .\gradlew.bat :app:testDemoDebugUnitTest -PenableMicrobenchmarks=true --rerun-tasks --tests "com.clhs.score.microbench.HotPathMicrobenchmarkTest"
   ```
   > **電源狀態校準方法**：測試過程曾出現主機於 AC 供電（快）與 Windows 平衡模式（慢約 `1.75x–4.18x`）間切換；因此每輪實測皆同步記錄未變更對照基準之中位數比值，交叉驗證後再與基準與前一已接受版本比較，不將主機電源波動誤判為程式碼優化。
5. **Macrobenchmark（實體裝置腳本保留）**：[`run_macrobenchmark.py`](../../android/scripts/run_macrobenchmark.py) 與 [`parse_macrobenchmark.py`](../../android/scripts/parse_macrobenchmark.py)。

---

## 3. 已發現的效能瓶頸與根本原因

1. **Gradle 預設記憶體不足與快取未啟用**：`gradle.properties` 原僅設定 `-Xmx2048m` 且未啟用 `org.gradle.caching` 與 `org.gradle.parallel`，導致 Kotlin/KSP/R8 承受 GC 壓力且跨建置重複工作。
2. **未子集化字型檔膨脹**：`huninn_regular.ttf` 保留 11,609 glyphs（含大量罕用漢字、擴展字集與直排表），單檔佔 `productionRelease` 下載大小 34.0%。
3. **`YouBikeRepository` 全量 DOM 解析與長期記憶體駐留**：每 60 秒輪詢將高達 8 MiB 回應存入 `feed: String?` 常駐記憶體，並建立全台灣數千站之 `JsonArray` DOM 樹。
4. **Room `ScheduleSnapshotDao` 與 `GradeCacheStore` 掃描放大**：`commit()` 迴圈內反覆呼叫 `rows(studentNo)` 形成 O(N*M) 查詢，`changes` 流與查詢拉取所有留存週次 `reportJson`；`GradeCacheStore.migrateSchedules()` 無完成旗標而於每次課表操作掃描全量 DataStore。
5. **`biweekly` + `vinnie` 重度依賴**：僅用於讀取非週期 `VEVENT` 7 個欄位，卻引入 690 KB JAR、全域反射 ProGuard 規則與緩慢的通用 iCal 物件模型。
6. **`OverviewCoordinator` 分頁切換重整與每分鐘重算放大**：`setClockEnabled(true)` 觸發 `refresh()` 拆解 `flatMapLatest` 並重讀兩次 `school-calendar.ics`；每分鐘重覆 `LocalTime.parse`、~18 次 `displayItems()` 與 per-item `SHA-256`。
7. **公告 HTML `node.absUrl()` 例外風暴**：`SchoolAnnouncementParser.parseArticle` 對每筆 `javascript:`／`mailto:` 連結呼叫 `node.absUrl()`，觸發建構 `java.net.URL` 並拋接 `MalformedURLException`（佔去 ~92% 耗時，基線達 `18.66 ms`）；`AnnouncementHtml` 亦於主執行緒解析 HTML。
8. **跨庫重複資源與 O(T²)/O(S²) 查表**：6 個公開來源各自建立 `OkHttpClient` 與 9 處獨立 `Json` 實例；`WeatherRepository.parseCwa` 具 O(T²) 要素掃描；`GradeReport.standardFor()` 線性掃描標準列表。
9. **Compose 穩定性缺失與逐幀重組風暴**：`java.time.*` 與 `JsonObject` 未宣告穩定、UI/Domain 模型缺少 `@Immutable`；`AnnouncementList`、`OverviewDashboard`、`OverviewDateTimeHeader`、`OverviewWidgetGrid`、`LocalNavigationClearance`、`AppNavigation.toEntries`、`PocketFloatingNavigation` 與 `SubjectTrendLineChart` 在 Composition 期間讀取捲動/動畫像素狀態並重複配置 `TextMeasurer`/`Path`/`Paint`/`Brush`。
10. **冷啟動串列瀑布流與 `startup-prof.txt` 汙染**：`MainActivity` 主執行緒同步讀 SharedPrefs、三段串列讀取設定與清理旗標、`AnnouncementReminderViewModel.init` 於未啟用提醒時仍喚起 `WorkManager.cancelUniqueWork`；`BaselineProfileGenerator.generateStartup()` 將引導頁與假資料錄入 `startup-prof.txt`（3.36 MB），迫使 R8 將全 App 大量類別塞入主啟動 `classes.dex`。

---

## 4. 所有已保留的優化及其實測收益

| 編號 | Commit | 優化內容摘要 | 主要實測收益（對比初始基線／前一版本） |
| --- | --- | --- | --- |
| **H1** | `cd3d7a8a` | 調校 `gradle.properties`（`-Xmx4096m`、`kotlin.daemon.jvmargs=-Xmx2048m`、`caching=true`、`parallel=true`） | CC Miss **`-42.5%`**、CC Hit **`-19.8%`**、Uncached Clean Release **`-16.3%`**（`-39.09s`）、Cached Clean Release **`-96.6%`**、Cached Clean Demo **`-93.5%`**、Incremental **`-33.9%`** |
| **H2** | `7d43e0f4` | `huninn_regular.ttf` 子集化（保留全部 1,080 來源字元 + Big5 常用 5,401 字 + 標點/注音/水平排版特性；[`subset_huninn.py`](../../android/scripts/subset_huninn.py)） | `productionRelease` 下載體積 **`-1,289,828 B`（`-16.00%`）**、APK 總體積 **`-1,289,548 B`（`-9.91%`）**、字型檔 `-47.0%` comp |
| **H3** | `071061ee` | `YouBikeRepository` 純 Kotlin 串流掃描器、5 分鐘 TTL 索引、`ETag`/`304` 與靜態 `DateTimeFormatter` | `youBike_parse500Stations` 經對照校準後 **`-44.6%`** Median（`1.81x`）、P95 **`-29.1%`~`-44.9%`**（原始 `-86.8%`），消除 multi-MB 字串駐留 |
| **H4** | `268fee52` | `ScheduleSnapshotDao` 批次/投影/`COUNT(*)` 查詢 + `GradeCacheStore.migrateSchedules()` 快速路徑 | `scheduleSnapshotStore_saveWeek_32weeks` 對比 H3_R2 **`-19.4%`** raw / **`-56.9%`** 校準後（對比基線 `-82.2%`）；消除全表 `reportJson` 反序列化與 `asMap()` 掃描 |
| **H5** | `991536a9` | 以純 Kotlin RFC 5545 `VEVENT` 解析器取代 `biweekly` + `vinnie` | `schoolCalendar_biweeklyIcs120` 對比 H4_R2 **`-94.7%`（`18.92x`）**、對比基線 **`-96.0%`（`25.02x`）**；`productionRelease` APK **`-112.9 KiB`**、DEX **`-91.2 KiB`**、`-181` 類別、`-592` 方法 |
| **H6** | `4acf33e1` | `PeriodTime` 預解析、`PreparedSchedule` 快取 + FNV-1a 指紋、解耦 `setClockEnabled` 與雙重讀檔 | `overview_perMinuteRecompute120Events` 對比 H5 **`-59.5%`** raw / **`-55.6%`** 校準（`2.25x`）、對比基線 **`-87.3%`（`7.88x`）** |
| **H7a** | `7dce1252` | 公告單次 DOM 淨化、消除 `node.absUrl()` 例外、`safeAnnouncementWebUrl` 快速路徑與 `AnnouncementHtml` `Dispatchers.Default` 離主執行緒渲染 | `announcement_parseDetailHtmlClean` 對比 H6 `7,047.38 us` → **`109.80 us`（`-98.4%` / `64.2x`）**，對比基線 **`-99.4%`（`170.0x`）**；`announcement_parseFilterHtml` **`-52.2%`** |
| **H7b** | `caf31ad9` | 共用公開 `PublicNetworkClients`（`CookieJar.NO_COOKIES`）與 `JsonMappers`、`WeatherRepository`/`PersonalCalendarRepository` 下放 IO/Default、`CwaElementIndex`、`GradeReport.standardsByCleanName` | `gradeAnalysis_withComparison` `-12.5%` raw（7 科基準，大規模科目消除 O(S²)）、零對照退化；架構驗證 5 組冗餘公開連線池合併與離主執行緒解析 |
| **H8** | `25d03356` | 新增 [`compose-stability.conf`](../../android/app/compose-stability.conf)（`java.time.*`, `Json*`）+ 137 處實質不可變模型 `@Immutable` + 修正 `HingeGap` | `markedStable` **`0 → 131`**、有效穩定 **`58.8% → 75.3%`**、非穩定類別 **`193 → 116`（`-39.9%`）**、非穩定參數 **`981 → 613`（`-37.5%`）**、`0` unskippable-restartable |
| **H9a** | `849a171f` | 消除 `AnnouncementList` 捲動重組、`AnnouncementCard` `graphicsLayer` 滑動與 5 畫面 `LazyColumn` 唯一 `key`/`contentType` | 結構與 Preview 驗證：消除每像素列表重組並維持 `465/465` 命名可重組項目 skippable、`0` 穩定性退化 |
| **H9b** | `33381fc3` | 打斷 `OverviewDashboard`→`OverviewDateTimeHeader` 捲動重組、`LocalNavigationClearance` 改 `compositionLocalOf` + 容器隔離、`OverviewWidgetGrid` 記憶 Provider 與分離捲動定位、`ShimmerBlock` `drawWithCache` | 結構與 Preview 驗證：消除首頁捲動與編輯動畫逐幀全頁重組，維持 `469/469` skippable、`0` 退化 |
| **H9c** | `bc8a7322` | 快取 `OverviewState.forGeneration(null)`、下移 `AppShell` 訂閱與記憶 `NavEntry` 列表、延後 `PocketFloatingNavigation` 繪製、快取 `ScoreTheme` / `TextMeasurer` / 圖表 `Path`/`Paint` | 結構與 Preview 驗證：`470/470` 命名可重組項目 skippable、`totalGroups` `-4`、`memoizedLambdas` `+3`、消除導覽列與圖表捲動重組 |
| **H10a** | `b2e5ba99` | `MainActivity` 平行 `Dispatchers.IO` 預載並保留生物辨識鎖門檻、`SettingsViewModel` 立即就緒、`WorkManager` 懶載入與冷啟動 `cancel()` 防護、非主執行緒分析寫入、無小工具略過啟動同步 | 結構與測試驗證：消除主執行緒 SharedPrefs/WorkManager `workdb`/重複 DataStore 與空影格阻塞；`SM-S9260` 實機跳過故不另宣稱毫秒數 |
| **H10b** | `96bc173a` | 修復 `BaselineProfileGenerator.generateStartup()` 並清除 `startup-prof.txt`/`baseline-prof.txt` 非啟動與已移除依賴規則 | 主啟動 `classes.dex` **`3,161,880 B → 2,421,764 B`（`-740,116 B` / `-23.4%` vs H5；`-24.5%` vs 基線）**、`-662` 主 DEX 類別、`-2,936` 方法，`.github/scripts` 全過 |

---

## 5. 未被採用或已回退的實驗及其原因

1. **H7a 初版（`SchoolAnnouncements` 僅移除 CSS 選擇器與二次 `Jsoup.clean`）— 調整重作**：
   - 實測 `announcement_parseDetailHtmlClean` 為 `7,168.43 us`（對比 H6 `7,047.38 us` 反增 `+1.7%`，未達 `>= 25%` 門檻），僅 `announcement_parseFilterHtml` 改善 `-45.5%`。經二次剖析定位 `node.absUrl()` 拋接 `MalformedURLException` 後，於 H7a 修正版徹底解決並降至 `109.80 us`。
2. **H11（移除 `material3-adaptive-navigation-suite`、緊縮 `packaging.resources.excludes`、`schedule_widget_preview.webp`、移除全域 `-keepattributes`）— 已回退（REVERTED）**：
   - 實測 `productionRelease` APK 僅減少 `-83,409 B`（`-81.5 KiB` / `-0.72%`）、下載體積減少 `-35,576 B`（`-34.7 KiB` / `-0.53%`），未達預先定義之 `>= 100 KiB` 或 `>= 1%` 最小有意義改善門檻，且 DEX 微增 `+280 B`、移除 `META-INF/*.version` 與全域屬性規則效益不符風險。依變更接受標準全數安全回退，並於 `28addcad` 紀錄在案。

---

## 6. 優化前後全指標彙整比較（初始 Baseline vs Phase 4 最終累計）

> **量測基線**：初始 Commit `859c84ba`（`4cc23423`）｜**最終優化碼**：`96bc173a`（於紀錄 Commit `28addcad` 完成重測）。

### 6.1 Gradle 建置時間（`bench_build.py`）
| 情境 | Baseline Median (SD) | 最終 Median (SD) | 變化幅度 | 備註 |
| --- | --- | --- | --- | --- |
| Configuration (CC Miss, N=3) | `2.739 s` (`0.110 s`) | **`1.983 s`** (`0.193 s`) | **`-27.6%`** | 超越 `>= 10%` MMIT |
| Configuration (CC Hit, N=3) | `1.340 s` (`0.055 s`) | **`1.301 s`** (`0.073 s`) | **`-2.9%`** | H1 曾測得 `1.075 s`（`-19.8%`） |
| Clean `assembleDemoDebug` (Cache Hit, N=3) | `114.532 s` (`2.734 s`, 無快取基線) | **`8.846 s`** (`3.141 s`) | **`-92.3%`** | Build Cache 命中 |
| Clean `assembleProductionRelease` (Cache Hit, N=3) | `239.158 s` (`1.745 s`, 無快取基線) | **`9.533 s`** (`44.577 s`) | **`-96.0%`** | 首輪 `[86.34s, 9.53s, 8.74s]` |
| Clean `assembleProductionRelease` (`--no-build-cache`) | `239.158 s` (N=3, `1.745 s`) | **`118.042 s`** (N=1) | **`-50.6%`（`-121.1 s`**） | 平行執行 + Daemon 記憶體 + 少去 `biweekly` |
| Incremental Kotlin (`assembleDemoDebug`, N=3) | `11.286 s` (`1.203 s`, AC) | `17.779 s` (`10.763 s`, 平衡電源) | 主機電源差異 | 同條件 H1 AC 實測為 **`7.464 s`（`-33.9%`）** |

### 6.2 產物體積與 DEX 結構（`inspect_apk_size.py`）
| 指標（`productionRelease` unsigned） | Baseline (`859c84ba`) | 最終 (`96bc173a`) | 淨變化 |
| --- | --- | --- | --- |
| APK 總大小 | `13,016,854 B` (12.41 MiB) | **`11,611,671 B` (11.07 MiB)** | **`-1,405,183 B`（`-10.79%`）** |
| 預估下載大小（Download） | `8,058,975 B` (7.69 MiB) | **`6,705,974 B` (6.40 MiB)** | **`-1,353,001 B`（`-16.79%`）** |
| 總 DEX 大小 / Classes / Def Methods | `9,157,496 B` / `9,052` / `41,849` | **`9,065,652 B` / `8,833` / `41,461`** | `-91,844 B` / `-219` / `-388` |
| 主啟動 `classes.dex` 大小 / Classes / Methods | `3,209,236 B` / `3,289` / `16,301` | **`2,421,764 B` / `2,500` / `13,070`** | **`-787,472 B`（`-24.5%`）** / `-789` / `-3,231` |
| 次要 `classes2.dex` 大小 / Classes | `5,948,260 B` / `5,763` | `6,643,888 B` / `6,333` | `+695,628 B`（承接延後載入類別） |
| `res/4G.ttf` (`huninn_regular.ttf`) | `4,568,880 B` raw / `2,742,021 B` comp | **`2,347,312 B` raw / `1,452,471 B` comp** | **`-47.0%` comp** |
| `productionDebug` APK / Download | `67,645,057 B` / `25,457,087 B` | **`65,961,346 B` / `23,995,580 B`** | `-1,683,711 B` / `-1,461,507 B` (`-5.74%`) |

### 6.3 Compose 編譯器指標（`summarize_compose_metrics.py`）
| 指標 | Baseline | 最終 (`96bc173a`) | 變化 |
| --- | --- | --- | --- |
| `totalClasses` / `markedStableClasses` | `468` / `0` | `470` / **`131`** | `+131` 明確標註穩定 |
| `effectivelyStableClasses` | `275` (`58.8%`) | **`353` (`75.1%`)** | **`+78`**（`+16.3 pp`） |
| `inferredUnstableClasses` | `106` (`22.6%`) | **`82` (`17.4%`)** | **`-22.6%`** |
| `inferredUncertainClasses` (`runtime`) | `87` (`18.6%`) | **`35` (`7.4%`)** | **`-59.8%`** |
| 合計非穩定類別（`unstable + runtime`） | `193` | **`117`** | **`-39.4%`** |
| `knownUnstableArguments` / `unknownStableArguments` | `221` / `760` | **`165` / `462`** | **`-25.3%` / `-39.2%`** |
| `skippableComposables`（`module.json`）/ 頂層命名 `unskippable-restartable` | `1,803` / `0` | **`1,812`** / **`0`** | `470/470` 命名可重組項目可跳過 |

### 6.4 JVM 微基準測試（`HotPathMicrobenchmarkTest`，40 批次，最終執行於 Windows 平衡模式）
| Benchmark | Baseline Median (P95) | H3_R2 AC 對照 Median | 最終 Median (P95, SD) | 總體變化 (vs Baseline) |
| --- | --- | --- | --- | --- |
| `announcement_parseDetailHtmlClean` | `18,660.45 us` (`25,781.09`) | `3,400.14 us` | **`82.04 us`** (`116.69`, SD `23.20`) | **`-99.6%`（`227.5x`）** |
| `schoolCalendar_biweeklyIcs120` | `2,915.58 us` (`4,461.94`) | `756.86 us` | **`112.14 us`** (`150.31`, SD `27.09`) | **`-96.2%`（`26.0x`）** |
| `announcement_parseFilterHtml` | `353.79 us` (`636.14`) | `61.09 us` | **`43.13 us`** (`60.52`, SD `10.88`) | **`-87.8%`**（vs H3_R2 `-29.4%`） |
| `overview_perMinuteRecompute120Events` | `217.13 us` (`304.79`) | `35.68 us` | **`27.90 us`** (`31.82`, SD `4.78`) | **`-87.2%`**（vs H3_R2 `-21.8%`） |
| `youBike_parse500Stations` | `1,495.94 us` (`1,986.84`) | `198.01 us` | **`282.61 us`** (`434.03`, SD `80.55`) | **`-81.1%`** |
| `gradeCacheStore_loadGradeReport` | `239.91 us` (`290.84`) | `46.43 us` | **`48.47 us`** (`74.39`, SD `11.77`) | **`-79.8%`** |
| `scheduleSnapshotStore_saveWeek_32weeks` | `498.47 us` (`618.43`) | `109.77 us` | **`108.95 us`** (`121.24`, SD `14.69`) | **`-78.1%`**（P95 vs H3_R2 `-40.8%`） |
| `gradeCacheStore_saveGradeReport` | `1,977.12 us` (`2,390.25`) | `461.70 us` | **`446.81 us`** (`614.41`, SD `89.41`) | **`-77.4%`** |
| `scheduleSnapshotStore_selectedOverview_32weeks` | `173.56 us` (`198.00`) | `30.78 us` | **`41.67 us`** (`61.01`, SD `15.84`) | **`-76.0%`** |
| `json_scheduleReportRoundTrip` | `116.15 us` (`134.24`) | `24.12 us` | **`29.60 us`** (`47.97`, SD `8.75`) | **`-74.5%`** |
| `json_gradeReportRoundTrip` | `113.08 us` (`139.51`) | `25.31 us` | **`30.20 us`** (`55.20`, SD `11.67`) | **`-73.3%`** |
| `gradeAnalysis_withComparison` | `40.88 us` (`51.06`) | `10.31 us` | **`11.66 us`** (`20.20`, SD `3.58`) | **`-71.5%`** |
| `gradeSimulator_calculate` | `6.19 us` (`8.79`) | `1.54 us` | **`1.77 us`** (`3.03`, SD `0.62`) | **`-71.4%`** |
| `studentRecords_parseAll` | `164.79 us` (`205.93`) | `40.00 us` | **`47.66 us`** (`76.95`, SD `13.61`) | **`-71.1%`** |
| `parseScheduleItems_40slots` | `63.99 us` (`88.30`) | `15.46 us` | **`18.57 us`** (`36.11`, SD `7.70`) | **`-71.0%`** |
| `gradeSimulator_infer7Subjects` | `883.59 us` (`1,056.20`) | `223.09 us` | **`277.68 us`** (`386.18`, SD `70.58`) | **`-68.6%`** |
| `compareScheduleItems_40slots` | `10.72 us` (`15.59`) | `3.36 us` | **`3.58 us`** (`6.46`, SD `1.24`) | **`-66.6%`** |
| `weather_catalogDecodeAndSearch` | `1,130.87 us` (`1,508.07`) | `276.09 us` | **`381.72 us`** (`525.91`, SD `90.07`) | **`-66.2%`** |
| `announcement_parsePage20` | `52.44 us` (`83.81`) | `17.90 us` | **`18.57 us`** (`33.27`, SD `6.95`) | **`-64.6%`** |
| `weather_catalogSearchOnly` | `80.00 us` (`96.97`) | `17.28 us` | **`30.10 us`** (`37.52`, SD `5.95`) | **`-62.4%`** |
| `parseGradeReport_7subjects` | `26.25 us` (`28.88`) | `21.14 us` | **`23.79 us`** (`28.15`, SD `1.79`) | **`-9.4%`** |

---

## 7. 功能、視覺、安全性及相容性回歸驗證結果

於最終提交後由獨立驗證員（`verifier`）在 `28addcad` 執行完整回歸確認：
1. **完整交付 Warning Gate（`--warning-mode all`）**：
   - `:app:testDemoDebugUnitTest`：**90 個測試套件、897 個單元測試全數通過**（0 失敗、0 跳過），含 `ScoreViewModelTest` (38)、`SubjectTrendStateOwnerTest` (9)、`AppNavigationTest` (15)、`OpenSourceLicensesTest` (1) 等。
   - `:app:testProductionDebugUnitTest --tests 'com.clhs.score.FlavorConfigurationTest'`：**2/2 通過**。
   - `:app:lintDemoDebug`：所有變更檔案 **0 問題**（僅剩 1 筆既有與本次無關之 `SchoolCalendarScreen.kt` `UseOfNonLambdaOffsetOverload`）。
   - `:app:assembleDemoDebug` 與 `:app:assembleProductionDebug`：**BUILD SUCCESSFUL**（0 Kotlin 編譯警告）。
2. **安全與架構邊界驗證**：`ArchitectureBoundaryTest` **73/73 通過**（僅於 H5 同步移除已完全移除依賴 `biweekly` 之 2 條 ProGuard 字串檢查；其餘 Session 隔離、CookieJar、`maxRequestsPerHost = 4`、`CookieJar.NO_COOKIES`、Widget 資料隔離、生物辨識與隱私清理邊界全數維持）。
3. **Release R8 / 資源縮減 / Profile 驗證**：`:app:assembleProductionRelease -x validateSigningProductionRelease --warning-mode all` **BUILD SUCCESSFUL**（0 R8/ProGuard 警告）。
4. **CI 腳本離線測試**：`python -m unittest discover -s .github/scripts -p "test_*.py" -v`（**12/12 OK**）與 `baseline_profiles.py` 通過。
5. **Compose Preview 視覺回歸檢查**：透過 `android preview render ':app@demoDebug'` 渲染並以 `read_file` 目視檢查 **25 張 PNG**（涵蓋 `OverviewPreview`、`SchedulePagePreview`、`GradesAnalysisTabPreview`、`SchoolAnnouncementsPreview`、`OnboardingWelcomePreview` 淺/深色與多尺寸），確認 Huninn 字型、排版、陰影與圖表無任何退化。
6. **最小相容性與品質**：維持 `minSdk = 29`、`zh-TW` 文案、`git diff --check` 乾淨，未改動 `android/app/schemas/` Room schema。

---

## 8. 最終 Git Commit 清單與建置產物資訊

```text
4cc23423 perf(bench): add reproducible performance benchmark harness and baseline report
cd3d7a8a perf(build): enable gradle build cache, parallel execution, and tune daemon heaps
7d43e0f4 perf(size): subset huninn_regular font to save 1.23 MiB download size
071061ee perf(runtime): stream-parse YouBike feed and add ETag conditional caching
268fee52 perf(storage): optimize ScheduleSnapshotDao queries and memoize schedule migration
991536a9 perf(calendar): replace biweekly with pure-Kotlin RFC 5545 parser
4acf33e1 perf(overview): pre-parse period times, cache schedule projections, and avoid tab-switch refetch
7dce1252 perf(announcements): single-pass HTML sanitizer without absUrl exceptions and off-main rendering
caf31ad9 perf(network): share public OkHttp/Json clients, offload repo parsing, and index CWA/grade lookups
25d03356 perf(compose): add compiler stability config and mark immutable UI/domain models
849a171f perf(compose): eliminate AnnouncementList scroll recompositions and add LazyColumn keys
33381fc3 perf(compose): isolate Overview scroll/edit recompositions and optimize OverviewWidgetGrid
bc8a7322 perf(compose): stabilize nav entries, defer floating nav/chart draws, and cache theme/text metrics
b2e5ba99 perf(startup): parallelize launch IO, lazy-init WorkManager, and skip unpinned widget sync
96bc173a perf(startup): fix BaselineProfileGenerator and prune non-startup rules from startup-prof
4a98bb58 docs(perf): record H10b baseline profile pruning results
28addcad docs(perf): record H11 reverted APK polish experiment
```

- 最終未簽章驗證產物（`android/app/build/outputs/apk/production/release/app-production-release.apk`）：`11,611,671 B`（預估下載 `6,705,974 B`），`arm64-v8a` 單一 ABI、`zh-rTW` 資源過濾、`classes.dex` `2,421,764 B` + `classes2.dex` `6,643,888 B`。

---

## 9. 尚未解決的瓶頸、環境限制及後續改善方向

1. **環境限制 — 實體機與模擬器 Macrobenchmark 後續重測**：
   - 因使用者於 H1 階段指示跳過 `SM-S9260` 實機驗證，H9a–H10b（Compose 幀時間、啟動瀑布流、`startup-prof.txt` 精簡）在實體裝置上的最終毫秒數尚未重測；此外本機 `x86_64` AVD 因 `benchmark` buildType 固定 `abiFilters += "arm64-v8a"` 而無法安裝。建議後續於實體 `arm64-v8a` 裝置執行 `android/scripts/run_macrobenchmark.py` 與手動觸發 `android-baseline-profiles.yml` 重新產生實測 Profile 並確認幀時間與冷啟動收益。
2. **`multiplatform-markdown-renderer`（~1.07 MB 原始依賴）**：
   - 目前僅用於 `UpdateResultDialog.kt` 顯示 GitHub Release Notes；若後續需進一步壓縮約 400–600 KB DEX，可評估以輕量純 Compose `AnnotatedString` Markdown 解析器取代並同步更新授權清單。
3. **`SessionStore.storageMutex` 跨協程序列化讀取**：
   - 並行查詢歷史成績/趨勢時，`SchoolGradeRepository` 仍會多次取得 `SessionStore.storageMutex` 並讀寫 `session_storage.pb`；因涉及極嚴格的登入撤銷與代際隔離邊界，本次未冒險重構，建議日後搭配專屬狀態機測試獨立優化。
4. **`SchoolCalendarScreen.kt` 既有 Lint (`UseOfNonLambdaOffsetOverload`)**：
   - 可於後續 UI 維護時改為 lambda `offset { ... }` 以進一步消除日曆列表位移時的潛在重組。
5. **新字元補充提醒**：
   - 日後若於 UI 新增 Big5 常用 5,401 字以外之罕見繁體中文字元，請重新執行 `python android/scripts/subset_huninn.py` 重新子集化 `huninn_regular.ttf`（目前可透過系統後備字型顯示，不影響正確性）。
