# Android 效能評測與優化報告

本文件記錄 CLHS Pocket Android（`com.clhs.score`）的效能基準、評測方法、實驗與決策，供後續版本做效能回歸監測。
**除特別標示外，所有執行期數據都是模擬器診斷值，不能當成實機效能宣稱。**

## 1. 基準與測試環境

| 項目 | 值 |
| --- | --- |
| 原始 commit | `859c84b`（`origin/dev`，2026-12-05） |
| 主機 | x86_64 Linux（Ubuntu），8 核、約 31 GB RAM、KVM，無實體 GPU |
| JDK / Gradle | OpenJDK 25.0.5.1 / Gradle 9.8.2（configuration cache 開啟） |
| AGP / Kotlin | AGP 9.4.1 / Kotlin 2.4.21（Compose compiler：Strong Skipping 開啟） |
| Benchmark 函式庫 | androidx.benchmark macro-junit4 1.5.0、uiautomator 2.4.1 |
| 模擬器 | AVD `perf`：API 35 Google APIs x86_64、Pixel 6 尺寸、4 核、4 GB、`-gpu swiftshader_indirect -no-snapshot` |
| 待測 APK | `demoBenchmarkRelease`（假資料、R8 縮減、可 profile），journey 見 `android/benchmark/` |
| 實機 | 無（環境限制，見第 9 節） |

### 1.1 執行期基準（B0，模擬器，15 次）

`results/baseline/`（`summary.md`、原始 `benchmarkData.json.gz`）。這組數據是在第 2.2 節的 harness 修正前量測，之後的 A/B 以 `results/b0-ab/` 為準：

| Benchmark | Metric | Median | P90 | P95 | P99 | CV |
|---|---|---:|---:|---:|---:|---:|
| cold | timeToInitialDisplay (ms) | 837.3 | 929.1 | 962.8 | 1016.6 | 8.5% |
| cold | timeToFullDisplay (ms) | 1459.8 | 1858.4 | 2032.6 | 2124.9 | 16.9% |
| warm | timeToInitialDisplay (ms) | 209.6 | 247.4 | 267.4 | 299.2 | 26.2% |
| warm | timeToFullDisplay (ms) | 920.7 | 1040.0 | 1121.2 | 1190.4 | 11.7% |
| hot | timeToInitialDisplay (ms) | 135.3 | 203.1 | 232.5 | 275.7 | 36.6% |
| 導覽＋課表／成績捲動 | frameDurationCpu (ms) | 59.0 | 73.2 | 81.8 | 119.9 | 43.2% |
| 導覽＋課表／成績捲動 | frameOverrun (ms) | 65.6 | 87.1 | 99.8 | 154.2 | 53.1% |

### 1.2 建置時間基準（Gradle Profiler，模擬器關閉）

`results/build-baseline/`，於 `859c84b` 的獨立 worktree、warm daemon 執行：

| 情境 | n | Median | P90 | CV |
|---|---:|---:|---:|---:|
| `assembleDemoDebug` 無變更（up-to-date） | 10 | 0.22 s | 0.27 s | 14.5% |
| 只做 configuration（丟棄 configuration cache） | 10 | 0.38 s | 0.46 s | 12.1% |
| 非 ABI Kotlin 變更後 `assembleDemoDebug` | 10 | 2.22 s | 2.61 s | 11.2% |
| ABI Kotlin 變更後 `assembleDemoDebug` | 10 | 2.48 s | 2.80 s | 13.1% |
| clean `assembleDemoDebug` | 6 | 32.7 s | 34.0 s | 4.3% |
| clean `assembleProductionRelease`（R8） | 4 | 104.6 s | 105.3 s | 1.6% |

`--profile` 拆解：clean debug 以 `compileDemoDebugKotlin`（30.7 s）為主，其次 `dexBuilder`（8.4 s）、`mergeExtDex`（7.8 s）、KSP（7.8 s）。
clean release 以 `minifyProductionReleaseWithR8`（86.7 s）與平行執行的 `lintVitalAnalyzeProductionRelease`（75.3 s）為主。

### 1.3 產物大小基準（`productionRelease`，arm64-v8a）

| 項目 | 大小 |
| --- | ---: |
| APK | 13,033,074 B |
| `classes.dex` + `classes2.dex` | 3,209,236 B + 5,948,260 B |
| `resources.arsc` | 272,980 B |
| Huninn 字型（`res/font/huninn_regular.ttf`） | 4,568,880 B（APK 內壓縮後 2,742,021 B） |
| `assets/dexopt/baseline.prof` / `.profm` | 18,353 B / 1,122 B |
| 原生函式庫 | 2 個，共 20,472 B |

## 2. 評測方法與指令

所有指令都在 `android/` 下執行。

```bash
# 執行期：Macrobenchmark（模擬器需先開機；結果在 build/perf/macro/<label>/）
ANDROID_SERIAL=emulator-5554 scripts/perf/run_macrobenchmark.sh <label> 15
# 只跑單一測試（逗號分隔多個方法時只會執行第一個）
ANDROID_SERIAL=emulator-5554 scripts/perf/run_macrobenchmark.sh <label> 15 com.clhs.score.benchmark.StartupBenchmark#coldStartup

# 兩次結果比較：中位數變化、bootstrap 95% CI、Mann–Whitney U
python3 scripts/perf/compare_macrobenchmark.py <before>/benchmarkData.json <after>/benchmarkData.json

# Perfetto：主執行緒 slice 彙總
python3 scripts/perf/trace_main_thread.py com.clhs.score.demo <trace>... --top 40 --max-depth 3

# 建置時間：Gradle Profiler（必須共用 ~/.gradle，否則隔離的 user home 無法解析 plugin）
gradle-profiler --benchmark --gradle-user-home ~/.gradle --project-dir . \
  --scenario-file scripts/perf/build.scenarios --output-dir <out> up_to_date config_cache_miss \
  incremental_non_abi incremental_abi clean_demo_debug clean_production_release
python3 scripts/perf/summarize_gradle_profiler.py <out>/profile.log
```

- 執行期比較一律使用同一台模擬器、同一份假資料、同一 journey、同樣 15 次迭代；Macrobenchmark 預設 `CompilationMode.Partial`（有 profile 時用 profile），每次 cold start 前 kill process 並 drop caches。
- 模擬器會觸發 Macrobenchmark 的 `EMULATOR` 錯誤，runner 只在偵測到模擬器時加上 `suppressErrors=EMULATOR`。
- 畫格指標以「每次迭代的 P50／P90」做比較，因為同一次迭代內的畫格彼此相關，直接合併上萬個畫格會高估顯著性。
- 建置時間量測時關閉模擬器；release 建置使用存放在 repo 外的一次性簽章金鑰。
- `summarize_gradle_profiler.py` 解析 `profile.log`，因為 `benchmark.csv` 的情境標題含逗號且不同 warm-up 次數的欄位會錯位。

### 2.1 有效改善門檻

依 B0 的自然波動訂定：

| 指標 | 門檻 |
| --- | --- |
| 啟動時間（cold TTID CV 8.5%、TTFD 16.9%） | 中位數改善 ≥ 10%，且 bootstrap 95% CI 不含 0、Mann–Whitney p < 0.05；不得有其他啟動指標顯著退化 |
| 畫格指標 | 同上；但模擬器畫格主要受 SwiftShader 影響（見第 3 節），只作為退化警示 |
| 建置時間 | 中位數改善 ≥ 2×CV（clean 約 ≥ 10%、增量約 ≥ 25%），且其他建置情境不退化超過其 CV |
| 產物大小 | 決定性指標；任何縮減都需功能等價（不移除字型字符、授權文字或功能） |

### 2.2 模擬器漂移與 A/B 規則

同一份程式碼（`859c84b`，無 profile 實驗）在不同時間重跑兩次，`warmStartup` TTID 中位數從 209.6 ms 變成 261.3 ms（+24.7%，CI [+11.0, +53.0]，p = 0.018），比較工具判定為「顯著」（`results/b0-rerun/`）。
Profile 實驗（E1）的兩輪 A/B 也出現方向相反的「顯著」畫格差異（見第 5 節）。
因此在這台模擬器上，單次前後比較最多只能偵測約 ±15–25% 以上的穩定差異；任何保留的執行期優化都必須在交錯執行（A→B→A→B）的多輪 A/B 中方向一致，單輪顯著不足以保留。

`results/b0-ab/` 是 harness 修正後、模擬器冷開機重啟後的無 profile 基準：

| Benchmark | Metric | Median | P90 | P95 | P99 | CV |
|---|---|---:|---:|---:|---:|---:|
| cold | timeToInitialDisplay (ms) | 776.3 | 826.1 | 850.9 | 879.5 | 7.3% |
| cold | timeToFullDisplay (ms) | 1597.2 | 1700.8 | 1704.4 | 1704.5 | 10.2% |
| warm | timeToInitialDisplay (ms) | 224.9 | 300.4 | 309.3 | 314.4 | 46.8% |
| warm | timeToFullDisplay (ms) | 981.3 | 1044.9 | 1118.6 | 1245.5 | 18.0% |
| hot | timeToInitialDisplay (ms) | 115.6 | 140.9 | 145.5 | 145.9 | 20.6% |
| 導覽＋捲動 | frameDurationCpu (ms) | 64.4 | 79.0 | 86.5 | 121.9 | 52.2% |
| 導覽＋捲動 | frameOverrun (ms) | 74.6 | 96.1 | 106.4 | 164.8 | 61.6% |

### 2.3 記憶體與閒置狀態（模擬器，假資料，單次觀察）

完成 demo 登入並停在「首頁」後：`dumpsys meminfo` TOTAL PSS 88.5 MB（Java heap 22.6 MB、Native heap 21.5 MB、Code 12.1 MB），RSS 232.8 MB。
閒置 10 秒期間 `dumpsys gfxinfo` 繪製 0 個畫格、`top` 顯示 CPU 0%，首頁沒有持續動畫或背景輪詢造成的閒置耗電。

## 3. 瓶頸與根本原因

| 範圍 | 觀察 | 判斷 |
| --- | --- | --- |
| 冷啟動 | 最大的啟動畫格 170–530 ms 中，主執行緒 99% 在 `postAndWait` 等 RenderThread；App 端 Compose recompose／measure 每個畫格約 2–3 ms | RenderThread 在 SwiftShader 上做 Skia shader 編譯（`shader_compile` 約 470 ms、`cache_miss`），屬於模擬器 GPU 模擬成本，不是 App 的 CPU 工作 |
| 冷啟動（App 端） | `bindApplication` 100–170 ms，其中 `OpenDexFilesFromOat` 約 75 ms；AndroidX Startup 初始化器合計 < 5 ms；`reportFullyDrawn` 前背景執行緒主要是 binder 與 JIT | 沒有單一可移除的初始化成本 |
| 導覽／捲動 | 主執行緒約 52 s／57 s 在 `postAndWait`；RenderThread `eglSwapBuffersWithDamageKHR` 約 40 s | 畫格指標被 SwiftShader 主導，模擬器無法判斷 App 端渲染優化的效果 |
| Compose 穩定性 | Compose compiler report：2,611 個 composable、1,803 個 skippable，Strong Skipping 開啟（不穩定參數仍會以 instance equality 跳過） | 沒有可量測到的不必要重組熱點 |
| 建置 | clean debug 以 Kotlin 編譯（30.7 s）為主；clean release 以 R8（86.7 s）與平行的 lintVital（75.3 s）為主；configuration cache 命中時無變更建置 0.22 s | 建置設定已使用 configuration cache；R8 與 lintVital 是發布正確性所需 |
| APK | 最大單項是 Huninn 字型（壓縮後 2.74 MB，約占 APK 21%），其次是兩個 DEX（9.2 MB 未壓縮） | 字型涵蓋使用者內容可能出現的 CJK 字元，不能在無字元使用資料的情況下裁切；R8 與資源縮減已開啟，只打包 arm64-v8a |

## 4. 已保留的變更

這次沒有任何產品程式碼或正式建置設定的變更達到第 2.1 節的門檻，因此**沒有宣稱任何 App 效能收益**。保留的都是量測基礎設施：

| Commit | 內容 | 原因 |
| --- | --- | --- |
| `74a0ed9` | Macrobenchmark 迭代次數可用 `benchmarkIterations` instrumentation 參數設定（預設維持 5）；加入結果摘要腳本 | 15 次迭代才能估計 P90／P95 與 CV |
| `1cf28e5` | Benchmark onboarding 流程改用目前 `dev` 的文案（選擇外觀／暫時不要／登入校務帳號） | 舊選擇器讓整個 benchmark 在 `dev` 上無法執行 |
| `5400ed3` | 啟動 benchmark 等到「首頁」出現並 `waitForIdle` 後才結束迭代 | TTFD 較慢時 trace 會在 `reportFullyDrawn` 後的畫格送到 RenderThread 前停止，`StartupTimingMetric` 直接讓測試失敗（每次都重現）；只延長 trace，不改變量測區間 |
| `0917280`、`85c324c` | `scripts/perf/`：Macrobenchmark runner、統計比較、Perfetto 主執行緒分析、Gradle Profiler 情境與摘要 | 讓之後的版本可以重跑同一套量測 |

## 5. 未採用或已回退的實驗

| # | 假設 | 結果 | 決策 |
| --- | --- | --- | --- |
| E1 | demo 的 minified 變體也使用 `productionRelease` 的 Baseline／Startup Profile，讓 benchmark 量到正式版實際發布的 profile（`b0bbd30`） | 第一輪：導覽畫格 P50 +12.4%（變差、顯著），啟動不顯著。harness 修正後第二輪（`results/b1-ab/compare-vs-b0-ab.md`）：畫格 P50 −12.3%（變好、顯著），但 cold TTID +12.9%（變差、顯著）。兩輪方向相反 | 回退（`70eae9f`）。差異無法和模擬器漂移區分；正式版本來就使用已提交的 profile，這個實驗只影響 benchmark 變體 |
| E3 | 在 splash 釋放前先解析初次生物辨識鎖，省一次 `LaunchedEffect` 畫格 | cold TTID 793 → 1412 ms（首個畫格變成完整內容），TTFD 1464 → 1591 ms | 回退 |
| E4 | Gradle daemon heap `-Xmx2048m` → `-Xmx4g` | clean debug +10%，clean release −4%（在 CV 內） | 回退 |
| E5 | 預設開啟 `org.gradle.caching` | clean 命中：debug 35.2 → 1.7 s、release 104.6 → 2.9 s；但未命中＋寫入 43.2 s（+23%），非 ABI 增量 2.05 → 4.56 s、ABI 增量 2.36 → 4.37 s | 不改預設。切換分支或 clean 後重建時可手動加 `--build-cache` |
| — | 移除 AndroidX Startup 初始化器 | 合計 < 5 ms，低於門檻 | 未實作 |
| — | 裁切 Huninn 字型 | 可省約 2 MB，但會讓使用者內容中的罕用字回退成系統字型 | 未實作（違反「不降低畫面品質」） |

## 6. 前後數值

因為沒有保留產品變更，最終 App 的執行期與產物大小和 `859c84b` 相同：

- 執行期：見第 1.1 與 2.2 節（`results/baseline/`、`results/b0-ab/`）。
- 建置時間：見第 1.2 節；E4／E5 的前後數值見第 5 節與 `results/e4-xmx4g-rejected/`、`results/e5-build-cache/`。
- 產物：`productionRelease` APK 13,033,074 B，未變更（`android/app/` 的 production 原始碼與建置設定都沒有修改）。

## 7. 回歸驗證

| 檢查 | 結果 |
| --- | --- |
| `:app:testDemoDebugUnitTest` | 893 個測試，0 失敗、0 略過（實際執行，非 UP-TO-DATE） |
| `:app:testProductionDebugUnitTest --tests 'com.clhs.score.FlavorConfigurationTest'` | 2 個測試，0 失敗 |
| `:app:lintDemoDebug` | 通過；3 個既有警告（`AndroidGradlePluginVersion`、`SubjectTrendLineChart.kt` 的 `FrequentlyChangingValue`、`SchoolCalendarScreen.kt` 的 `UseOfNonLambdaOffsetOverload`），都在這次未修改的檔案 |
| `:app:assembleDemoDebug`、`:app:assembleProductionDebug`、`:benchmark:assembleBenchmarkRelease` | 通過 |
| Macrobenchmark（模擬器，假資料） | `StartupBenchmark` 4 個測試在 harness 修正後全部通過（`results/b0-ab/`、`results/b1-ab/`） |

`android/app/` 沒有任何差異（E1 已回退），因此 App 的功能、畫面、安全性與相容性行為和 `859c84b` 相同；登入、課表、成績、通知等 UI 流程沒有另外做裝置回歸，原因是產品程式碼未變更。
最低版本（API 29）與實機相容性沒有實測，因為環境只有 API 35 模擬器。

## 8. 最終 commit 與產物

- 分支 `devin/1796456294-perf-optimization`，基於 `859c84b`；commit 清單見第 4、5 節。
- `productionRelease` APK：13,033,074 B（arm64-v8a，R8 與資源縮減開啟），與基準相同。
- 原始數據：`results/*/benchmarkData.json.gz`（`scripts/perf/*.py` 可直接讀取 `.gz`）；Perfetto trace 太大沒有提交，可用第 2 節的指令重新產生。

## 9. 尚未解決的瓶頸、環境限制與後續方向

- **沒有實機**：所有執行期數據都來自 SwiftShader 模擬器，GPU 成本（shader 編譯、buffer swap）主導畫格與冷啟動。App 端的渲染、Baseline Profile 與 Compose 優化要在實機（至少一台低階與一台中階 arm64 裝置）上用同一套 `scripts/perf/` 重新量測才能判斷。
- **模擬器漂移**：同一份程式碼重跑會出現 ±15–25% 的「顯著」差異；之後的實驗要用交錯的多輪 A/B。
- **E1 需要實機重測**：demo benchmark 目前只帶函式庫的 profile，量不到正式版 profile 的效果；可在實機上重做 E1 判斷是否要讓 benchmark 變體使用正式 profile。
- **字型**：若之後有使用者內容的字元統計，可評估以涵蓋率驗證過的子集字型取代完整 Huninn 字型（約 2 MB）。
- **建置**：release 建置的瓶頸是 R8（86.7 s）；CI 上若能保留 Gradle build cache，clean release 可從約 105 s 降到約 3 s（E5 的命中數據），但需要在 CI 設定中另外評估快取上傳成本。
- **Compose lint 警告**：`FrequentlyChangingValue`（`SubjectTrendLineChart.kt`）與 `UseOfNonLambdaOffsetOverload`（`SchoolCalendarScreen.kt`）可能造成多餘的重組，應在實機上量測後再修改。
- **未量測**：網路請求吞吐量（需要可控的測試伺服器，demo 的 YouBike 使用公開 live API）、WorkManager 背景喚醒與實機耗電。
