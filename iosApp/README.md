# 壢中 Pocket iOS

原生 SwiftUI App，支援 iPhone 與 iPad，最低支援 iOS 18.0。顯示名稱為「壢中 Pocket」，Bundle ID 為 `com.clhs.pocket.ios`；Widget extension 為 `com.clhs.pocket.ios.widgets`。共用模型與業務規則由 `android/shared` 編譯成 `PocketShared`。架構與安全界線見 [iOS 架構](../docs/architecture/ios.md)。

## 需求

- macOS 與 Xcode 26
- JDK 25
- Android SDK Platform 37、Build Tools 37.0.0
- [XcodeGen](https://github.com/yonaskolb/XcodeGen) 2.40.0 以上（產生 Xcode project）

`iosApp/CLHSPocket.xcodeproj` 由 `iosApp/project.yml` 產生，不納入版本控制。

## 建置與執行

```sh
cd iosApp
xcodegen generate
xcodebuild -project CLHSPocket.xcodeproj -scheme CLHSPocket \
  -destination 'platform=iOS Simulator,name=iPhone 17' \
  CODE_SIGN_IDENTITY=- -derivedDataPath "$TMPDIR/pocket-ios" build
open -a Simulator
open -a Xcode CLHSPocket.xcodeproj
```

若名稱不同，將 destination 改為本機已安裝的 Simulator。在 Xcode 選擇 `CLHSPocket` scheme 與相同 Simulator 後按 Run。Xcode build phase 會執行 `:shared:embedAndSignAppleFrameworkForXcode`，不需手動先產生 framework。App Lock、示範登入等啟動參數僅供 Debug 使用，不是正式登入方式。

## 測試

```sh
# Kotlin/Native common tests 與 framework
cd android
./gradlew :shared:iosSimulatorArm64Test :shared:linkDebugFrameworkIosSimulatorArm64 \
  --no-configuration-cache --warning-mode all

# 產生 Xcode project
cd ../iosApp
xcodegen generate

# Swift 單元測試
xcodebuild -project CLHSPocket.xcodeproj -scheme CLHSPocket \
  -destination 'platform=iOS Simulator,name=iPhone 17' \
  CODE_SIGN_IDENTITY=- -only-testing:CLHSPocketTests test

# UI 流程與截圖
TEST_RUNNER_SHOT_DIR="$TMPDIR/pocket-shots" xcodebuild \
  -project CLHSPocket.xcodeproj -scheme CLHSPocket \
  -destination 'platform=iOS Simulator,name=iPhone 17' \
  CODE_SIGN_IDENTITY=- -only-testing:CLHSPocketUITests \
  -resultBundlePath "$TMPDIR/pocket-ui-$(date +%s).xcresult" test
```

`kmp-ios.yml` 也會在 `macos-26` 建置 Release Simulator app 並驗證不帶啟動參數時可正常啟動。Linux 可執行 `:shared` 的 metadata 與 Android host tests，但不能執行 Xcode、iOS framework link 或 iOS Simulator 測試。UI 流程支援 `TEST_RUNNER_CONTENT_SIZE=UICTContentSizeCategoryAccessibilityXL`。

正式模式的訪客首頁與校務登入頁 UI 流程會連到學校、天氣與 YouBike 服務，預設略過；只有設定 `TEST_RUNNER_LIVE_NETWORK=1` 才執行，CI 不執行這些外部網路流程。測試須保留 ad-hoc signing（`CODE_SIGN_IDENTITY=-`）；不要設定 `CODE_SIGNING_ALLOWED=NO`，Keychain 測試與 App Group entitlement 需要簽署。

UI 變更後應在 Simulator 檢視淺色與深色畫面；建置或測試通過不代表完成視覺驗收。

## Debug 示範啟動參數

在 Xcode scheme 的 **Run → Arguments Passed On Launch** 設定。這些參數只在 Debug 建置生效，Release 不使用測試或示範參數。

| 參數 | 用途 |
| --- | --- |
| `-dataMode demo` | 使用示範資料；未指定時使用正式模式。 |
| `-session guest` / `demo` | 示範模式下以訪客或示範帳號啟動。 |
| `-demoClock 2026-11-18T10:35` | 固定示範時間。 |
| `-hasCompletedOnboarding NO` | 重新顯示歡迎畫面 |
| `-lockAuth succeed` / `manual` / `relock` | Debug 中以固定結果取代系統驗證。 |
| `-appLockEnabled YES` | 啟動時開啟 App Lock。 |
| `-platform.liveActivity NO` | 關閉 Live Activity。 |
| `-appearance system` / `light` / `dark` | 指定外觀。 |
| `-disableTips` / `-resetLocalState YES` | 隱藏操作提示／重設本機偏好，供測試使用。 |

## 取得與安裝 IPA

GitHub Actions 執行 **iOS IPA** workflow 後，從該次 run 的 artifact 下載 `CLHSPocket-ipa`；artifact 保留 30 天。`ios-vX.Y.Z` tag 會產生對應版本的 GitHub prerelease。一般分支或手動執行以 commit 短 SHA 作為版本，tag run 則使用 tag 中的 `X.Y.Z`；Build Number 使用 GitHub Actions `GITHUB_RUN_NUMBER`。

Artifact 是未使用 Apple Developer team 發佈簽署的 ad-hoc IPA，供 AltStore 側載，不是 App Store 發佈包。下載 `.ipa` 與 `.sha256` 後，可在 macOS 驗證：

```sh
shasum -a 256 -c CLHSPocket-<version>.ipa.sha256
```

校務系統只接受臺灣 IP，真實登入及登入後資料仍需在可連線的環境驗證。此專案目前沒有 Apple Developer team 簽署流程或 `PrivacyInfo.xcprivacy`，尚未準備好 App Store 或 TestFlight 發佈。

### AltStore Classic 與免費 Apple ID

AltStore Classic 重新簽署時會把 Bundle ID 改為 `com.clhs.pocket.ios.<TEAMID>`（Widget 為 `com.clhs.pocket.ios.<TEAMID>.widgets`），App Group 改為 `group.com.clhs.pocket.ios.<TEAMID>`，並把新的群組寫入 App 與 Widget 兩個 Info.plist 的 `ALTAppGroups`。`PocketPlatformID.appGroup`（`Widgets/Shared/ScheduleSnapshot.swift`）會優先使用 `ALTAppGroups` 中可開啟的群組，因此 App、Widget、Live Activity 與控制中心仍共用同一份快照。不要移除這段解析，也不要在其他程式碼硬寫群組名稱。一般簽署沒有 `ALTAppGroups`，會使用宣告的 `group.com.clhs.pocket.ios`。

使用免費 Apple ID 側載時：

- 本 App 需要 2 個 App ID（App 與 Widget extension），計入 Apple 每 7 天 10 個 App ID 的限制。同時啟用的側載 App 最多 3 個；iOS 13.5 以上 extension 不另外佔名額。
- 簽署 7 天後到期，需要在 AltStore 重新整理；到期後 App 與 Widget 都無法使用。
- 免費帳號不能使用遠端推播、Time Sensitive 通知與 SiriKit。本 App 不依賴這些能力：通知由本機排程，Live Activity 由 App 在本機更新，App Intents 與 App Shortcuts 不需要 Siri capability。Background Modes 可以使用，但背景更新的時機仍由系統決定。
- 改用不同 Apple ID 重新簽署會得到新的 Bundle ID 與 App Group，系統視為另一個 App；登入狀態、本機設定與 Widget 快照不會沿用，需要重新登入。

Widget 使用 App Group 快照；快照 entitlement 必須嵌入才有效。建置或測試不要關閉 code signing，否則 Widget 與 App Group 功能無法驗證。完整平台與隱私邊界見 [iOS 架構](../docs/architecture/ios.md)。
