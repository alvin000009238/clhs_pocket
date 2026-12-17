# 架構總覽

壢中 Pocket 包含原生 Android App、共用 Kotlin Multiplatform module `:shared`，以及原生 SwiftUI iOS App。Android `MainActivity` 組裝設定、登入狀態、外部入口與安全鎖，再交給 `ScoreApp`／App shell；公開內容可在未登入時使用，需要校務 Session 的畫面才由 `AuthGate` 顯示登入入口。iOS 由 `AppModel`、`LiveDataController` 與 `PocketBackend` 持有對應狀態及資料工作，SwiftUI view 僅呈現狀態。兩端共用可攜模型與規則，平台儲存、網路 adapter 與系統表面仍各自負責。

```mermaid
flowchart LR
    subgraph Android
        Main[MainActivity] --> Nav[Navigation 3 app shell]
        Nav --> UI[Compose UI] --> VM[ViewModel]
        VM --> Repo[Android repositories]
        Repo --> Client[專用網路 client]
        Repo <--> Cache[DataStore / encrypted storage / cache]
        VM --> Auth[AuthState / active session]
        VM --> Overview[OverviewCoordinator]
        Overview --> Public[公告 / 行事曆 / 天氣 / YouBike]
    end
    subgraph iOS
        App[iosApp SwiftUI] --> State[AppModel / LiveDataController]
        State --> Backend[PocketBackend]
        Backend --> Framework[PocketShared framework]
        Backend --> Adapter[URLSession / Keychain / protected files]
        App --> Snapshot[App Group schedule snapshot]
        Widget[Widget extension / App Intents] --> Snapshot
    end
    VM --> Shared[":shared KMP common logic"]
    Framework --> Shared
```

## 讀程式的推薦順序

1. [`MainActivity.kt`](../../android/app/src/main/java/com/clhs/score/MainActivity.kt)：組裝根層 state、深連結與安全鎖。
2. [`ui/navigation/AppNavigation.kt`](../../android/app/src/main/java/com/clhs/score/ui/navigation/AppNavigation.kt)：頂層目的地與各自 back stack。
3. 對應的 screen 與 ViewModel，例如 `ui/GradesScreen.kt`、`viewmodel/ScoreViewModel.kt`。
4. [`data/`](../../android/app/src/main/java/com/clhs/score/data/) 的 repository、client、cache 和 model。
5. 同名 unit test 或 [`ArchitectureBoundaryTest.kt`](../../android/app/src/test/java/com/clhs/score/ArchitectureBoundaryTest.kt)。

## 核心決策

- Android 保留單一 Compose app module `:app`，並以 `:shared` 提供 Android 與 iOS 共用的可攜邏輯；`iosApp/` 是原生 SwiftUI project，不承載 Android UI。
- 頂層導覽由 Navigation 3 擁有；每個頂層目的地保留自己的 stack。
- `AuthState` 是登入狀態唯一來源；公開 route 與需要 Session 的 route 由 route contract／`AuthGate` 區分，不以登入狀態切換兩套 App shell。
- `OverviewCoordinator` 聚合課表、公告、行事曆、提醒變更、天氣與 YouBike，畫面只 render 聚合後的 `OverviewState`。
- iOS 由 App 層的 state owner 管理 session 與載入，SwiftUI 不直接呼叫 repository 或持久化；共用計算留在 `PocketShared`，Apple API 由 iOS adapter 實作。
- 校務系統、公開校網、Widget 與 WebView 使用不同的資料與 session 邊界；iOS Widget extension 只消費經授權的 App Group 快照。
- 假資料是可重複的本機 UI 開發入口，不是另一套產品架構。

延伸閱讀：[模組與責任](modules.md)、[資料流](data-flow.md)、[導航](navigation.md)、[校務系統整合](school-system.md)、[iOS 架構](ios.md)。
