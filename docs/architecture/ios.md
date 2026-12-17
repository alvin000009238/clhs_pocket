# iOS 架構

壢中 Pocket 的 iOS 版本是原生 SwiftUI App，最低支援 iOS 18.0，支援 iPhone 與 iPad。共用 Kotlin 邏輯由 `android/shared` 編譯為 `PocketShared` framework；SwiftUI、登入介面與 Apple 平台整合仍由 `iosApp/` 負責。這不是 Compose Multiplatform UI。

## 模組與 targets

| 區域 | 責任 |
| --- | --- |
| `android/shared/src/commonMain/` | Android 與 iOS 共用的可攜模型、解析、計算、repository、資料來源與通知規劃；不依賴 Compose 或 Java API。 |
| `android/shared/src/androidMain/`、`android/shared/src/iosMain/` | 各平台的 Kotlin 實作。Android 使用 Java 型別 actual；iOS 使用共用來源集中的可攜時間與十進位型別。 |
| `android/shared/` → `PocketShared` | 提供給 `android/app` 與 iOS App 使用的 Kotlin Multiplatform framework。 |
| `iosApp/Sources/App/` | App 生命週期、session、分頁導覽、`AppModel` 與正式資料載入。 |
| `iosApp/Sources/Features/` | 原生 SwiftUI 歡迎、首頁、課表、成績、校園、個人與設定功能。 |
| `iosApp/Sources/Data/`、`iosApp/Sources/Security/` | `PocketBackend`、網路與受保護檔案儲存，以及 Keychain、App Lock、隱私遮罩與校務 WebView。 |
| `iosApp/Sources/Platform/`、`iosApp/Sources/Intents/` | Widget 快照發布、通知、Live Activities、背景更新、Deep Link、Spotlight 與 App Intents。 |
| `iosApp/Widgets/Extension/` | WidgetKit extension target，呈現課表 Widget 與課程 Live Activity；不連結 `PocketShared`。 |
| `iosApp/Widgets/Shared/` | App、Widget 與 Intent 共用的快照、授權與顯示模型。 |
| `iosApp/Tests/`、`iosApp/UITests/` | Swift 單元測試與 Simulator UI 流程。Widget 平台測試位於 `iosApp/Widgets/Tests/`。 |

`iosApp/project.yml` 定義 `CLHSPocket` App、`CLHSPocketWidgets` extension、`CLHSPocketTests` unit tests 與 `CLHSPocketUITests` UI tests。

## 職責與狀態所有權

- `android/shared` 擁有跨平台的領域模型與規則，例如課表／成績計算、首頁模型、時間處理、提醒規劃與資料 repository。Android 專屬的 Compose、Room、DataStore、WorkManager、Glance 與平台 adapter 留在 `android/app`。
- iOS 以 `PocketShared` 呼叫共用邏輯。`AppModel` 擁有 App session、導覽及本機偏好；`LiveDataController` 與 `PocketBackend` 負責正式資料載入、登入與帳號生命週期。SwiftUI view 呈現狀態，不直接擁有網路、repository 或持久化工作。
- `URLSessionTransport`、Keychain、檔案儲存、WebKit、通知、WidgetKit、BackgroundTasks 與 ActivityKit 是 iOS 平台責任；Swift adapter 不重複實作共用的成績、課表或提醒規則。
- Widget extension 與 App Intents 只讀 App Group 中經授權的課表快照，不連線到學校服務，不讀取 Keychain、Cookie 或成績。快照不含憑證或 Cookie；教師欄位只有在使用者選擇顯示時才發布。帳號與 generation 授權資料避免舊快照跨帳號沿用。
- Android 與 iOS 的平台能力不要求 API 一致：Android 保留原生通知、Widget 與背景工作；iOS 使用系統通知、WidgetKit、Live Activities 及由系統排程的背景更新。

## 安全與隱私不變條件

- 校務 session 與 CWA 金鑰放在 Keychain，使用 `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`；不同步至 iCloud，也不透過 App Group 分享。公開資料請求不取得學校 Cookie。
- iOS 網路傳輸採 ephemeral `URLSession`，只接受 HTTPS，不持久化 Cookie 或 HTTP cache，也不自動跟隨重新導向。校務 WebView 使用非持久資料存放區，只允許學校主機的 HTTPS 頁面／資源，不讀取密碼；登入回呼只接收必要的帳號與 Cookie。
- 私人帳號檔案位於 Application Support，排除備份並套用檔案保護；私人資料使用 `.complete`，公開資料與設定使用 `.completeUntilFirstUserAuthentication`。個人行程、匯出暫存檔與 App Group 快照亦排除備份；Widget 快照使用首次解鎖後可讀的保護等級，供系統在裝置鎖定時呈現。
- App Lock 的設定保存在 Keychain。每次鎖定狀態轉換都推進 generation，使過期的驗證結果與私人工作失效；受保護操作與 Deep Link 經解鎖 gate。App 失去作用中狀態時立即以不透明隱私畫面遮住內容並收起鍵盤。
- 登出、session 過期與刪除資料先撤銷 session／快照授權，再清除 Keychain、Cookie、私人快取、WebKit 資料、通知與平台資料。清除不完整會回報錯誤並留下待清除狀態；完成重試前不還原舊 session 或建立新 session。
- 通知不放入成績、Cookie、帳號或其他私人內容。點擊目的地以一次性 capability 表示；私人目的地先通過 App Lock，已失效、偽造或重複使用的 capability 不會導向內容。成績更新通知不顯示分數或排名。
- 通知安靜時段使用裝置當地時間；它只暫停背景成績與公告檢查，不影響上課前提醒、Widget 快照或 Live Activity。iOS 背景更新由系統決定是否執行，不作為提醒或 Widget 正確性的前提。

## 已知驗證限制

- 校務系統只接受臺灣 IP；真實登入、登入後私人資料及相關通知尚未以真實帳號驗證。
- App Group、檔案保護與 Live Activity 的實機行為仍需在實體裝置驗證；Simulator 和 CI 不等同實機驗收。VoiceOver 的實際朗讀操作亦未完成手動驗證。
- IPA 可供 AltStore 側載測試，但目前沒有 Apple Developer team 簽署流程或 `PrivacyInfo.xcprivacy`，尚未準備好上架 App Store 或發佈 TestFlight。

建置、測試與 IPA 取得方式見 [iOS 開發指南](../../iosApp/README.md)、[測試策略](../development/testing.md#ios) 與 [發布流程](../development/release.md#ios-ipa)。
