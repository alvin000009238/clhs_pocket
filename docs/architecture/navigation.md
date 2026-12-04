# 導航與外部入口

App shell 不論 Guest 或已登入都使用同一套 Navigation 3。`TopLevelDestination` 宣告「首頁、課表、成績、校園」的順序；`AppNavigationState` 持有四個 `rememberNavBackStack()`，因此切換頂層目的地不會清掉其巢狀返回紀錄。

```mermaid
flowchart TD
    Intent[launcher / app shortcut / scoreapp://schedule / notification] --> Target[AppLaunchTarget]
    Target --> Gate{登入與生物識別鎖}
    Gate -->|允許| Shell[AppNavigationState]
    Gate -->|未解鎖| Lock[BiometricLockScreen]
    Shell --> Stack[對應頂層 back stack]
```

## Route 與登入狀態

- `AppRoute.authRequirement()` 將 route 分為公開與需要校務 Session 兩類。首頁、校園、公告、行事曆、個人與設定相關頁面維持 Guest 可用；課表、當前課程通知設定、成績、成績模擬器、科目趨勢、缺曠統計、獎懲紀錄與校務系統入口需要登入。
- 受保護 route 由 `AuthGate` 顯示對應功能名稱、說明與圖示的登入入口；登入完成後只移除登入 route，保留使用者原本想開啟的目的地。課表與成績保留品牌與個人入口；缺曠、獎懲等子頁的登入提示使用相同浮動返回鍵。首頁與個人頁共用 `GuestLoginContent` 的緊湊登入卡片。
- App 圖示長按的「課表」捷徑使用 `scoreapp://schedule?entry=launcher_shortcut`，建置時依 variant applicationId 產生明確的自身套件與 `MainActivity` 目標，避免 Demo／Debug 入口交給其他安裝版本；沿用 `AppLaunchTarget.Schedule`、首次設定與登入 gate。`entry` 只標記入口來源，不能放入學生資料；處理後清除 Intent data，且不把捷徑誤記為 Widget 開啟。
- 設定頁的「啟動時開啟課表」偏好預設關閉並存在 `app_settings`。只有新建立的 Activity 收到一般桌面 `ACTION_MAIN`、沒有資料 URI 或明確 `AppLaunchTarget` 時，才把偏好轉為既有 `AppLaunchTarget.Schedule`；捷徑、通知及其他指定入口優先；設定載入期間收到的新指定入口同樣優先，套用啟動偏好前須再次確認沒有待處理目標。Android 還原的 Activity back stack 保留原目的地。切換偏好不會改變目前頁面。
- Welcome、外觀、權限、帳號保留同一個 `NavDisplay` 的四個首次設定 route，由 `OnboardingSceneStrategy` 共用固定頁框。只有內容以短距離水平位移與淡入淡出切換，返回鍵、進度列與底部操作位置固定；各步驟保留捲動位置。首次設定期間不顯示 App-level Navigation Bar／Rail。
- 首次設定以 `app_settings` 的 `has_completed_onboarding_v2` 判定。缺少旗標時原子清空 App 設定並寫入 `false`，所以舊版升級會重跑 Welcome；完成或選「稍後登入」後寫入 `true`，後續啟動不再重設。這與 session authority 分開：舊 session 不遷移，私人功能需要重新登入，新格式 VALID session 則保留正常 restore。
- 各頂層頁的帳號按鈕直接開啟 `GeneralSettingsRoute`。同一頁顯示學生資料、帳號安全、確認登出，以及外觀、啟動、通知、背景工作、使用統計與關於。Guest 可在這裡登入或使用公開設定。使用統計、開源授權、開發者選項與背景工作狀態各自保有子頁。還原舊版堆疊時，將 `PersonalRoute` 替換為 `GeneralSettingsRoute`，並將相鄰的舊個人頁與設定頁合併成一層。
- `AttendanceRoute` 與 `MeritRoute` 由 `AuthGate` 保護，登入後沿用原目的地載入紀錄。兩頁消費 `ScoreViewModel.studentRecords`，只在進入時按需載入；學期選擇、更新與重試交回同一個 state owner。缺曠的學期摘要／明細與歷年統計、獎懲的明細與歷年統計保留各自載入和錯誤狀態。歷年表格預設收合，沿用校方頁面的年級相對欄名「一上」至「三下」，未提供的值顯示「—」，不推算功過。缺曠摘要預設只顯示非零類別，可展開全部；各類皆為 0 時明確顯示零值狀態。獎懲以校方分類提供篩選，不依文字推算獎或懲。
- 個人與設定頁使用開啟時所在的頂層 stack。校園的缺曠統計與獎懲紀錄卡片開啟校園 stack 下的子頁，返回時回到校園。紀錄只保存在記憶體，身分變更時同步清除。

- `SchoolCalendarRoute(eventId)` 可攜帶校方事件 ID。近期行程與倒數卡片使用此入口開啟對應詳情，並定位到事件當日。指定的已結束事件仍可開啟，來源缺少事件時在詳情中提示。首頁用 `PersonalCalendarLaunch` 開啟個人詳情或新增表單，關閉後回首頁。從倒數開啟的詳情關閉後留在當日行事曆，舊版倒數路由也會導向移轉後的個人行程。
- 校園行事曆以同一條捲動內容呈現月曆與單日行程，或依日期分組的月份清單。頁內搜尋涵蓋快取校曆與個人行程，區分進行中／即將到來與過往。由結果開啟詳情時保留搜尋與捲動位置。
- 校園右上角膠囊的搜尋入口開啟公開的 `CampusSearchRoute`，單一關鍵字同時搜尋學校公告與尚未結束的行事曆事件（標題／地點）。兩個既有 ViewModel 由搜尋 route 各自持有，不改原公告頁篩選或行事曆搜尋；公告沿用伺服器搜尋、自動分頁與成功開啟後的已讀處理，事件沿用 `SchoolCalendarRoute(eventId)` 定位。輸入停頓 250ms 後送出，不記錄關鍵字到 Analytics。分類 Chips 只改顯示，不重新查詢；只看行事曆時不預取公告。關鍵字、分類與捲動位置在返回時還原，公告維持既有未讀／置頂優先，不宣稱全庫相關性排序。

頂層首頁沿用 `OverviewRoute`／`TopLevelDestination.Overview` 等內部識別；頁面更名不更動 route、儲存鍵或分析事件 ID。成績摘要是另一個功能，不隨首頁更名。

## 維護規則

- 手機直向使用 `PocketFloatingNavigation`，外層為官方 `HorizontalFloatingToolbar`；四個入口永遠 icon-only，未讀只顯示 dot。寬度達 600dp，或可用高度不足 480dp 時使用 Navigation Rail；兩種版面共用同一選取狀態與四組 stack。
- 頂層導航只在首頁、課表、成績、校園 root 顯示；公告詳情、成績詳情、設定、登入與其他子頁均隱藏，子頁 entry 的 overlay clearance 歸零。IME 顯示時 floating toolbar 淡出，不移到鍵盤上方。Toolbar 不接受 contextual action。
- 導航可見性與 root 幾何空間分開：shell 以目前視窗的 Bar／Rail 版面提供 `LocalRootNavigationClearance`，`toEntries` 依 entry 自身 route 提供 `LocalNavigationClearance`。root 即使正在 push／pop 子頁或隱藏導航，仍使用當下 root clearance；子頁始終為零，不能隨全域 currentRoute 改變背景 root 的高度。旋轉、resize 及共享導航尺寸變更仍即時重算，不快取首次量測值。Compact 沿用共享 clearance，不因 toolbar 動畫改變捲動範圍；RootScroll 註冊仍由原本的 active stack／scene 控制。
- `NavEntry.contentKey` 包含所屬頂層目的地，避免不同 stack 中的「個人」等共用 route 共用 saveable state／ViewModel。切換不 pop；重選先 pop 到 root，在 root 則交給既有 scroll owner 回頂端。重選不重建 route、不觸發 reload 或 haptic。
- Overlay 間距由 shell 的 `LocalNavigationClearance` 統一提供；頁面使用 `PocketScaffold` 安排 Snackbar／FAB，`navigationContentPadding` 加在 scroll content 內。`PocketScaffold` 扣除 overlay 間距時仍保留 `contentWindowInsets` 的系統底部安全間距，即使頁面沒有 bottomBar。自訂 viewport 必須把相同 clearance 加入捲動 extent；原生 WebView 保留安全 viewport。不要在各頁複製 toolbar 尺寸。
- Compact 只觀察已消耗的垂直 user scroll，不消耗手勢或隱藏入口；滑動 indicator、shape morph、icon 與 IME 動效沿用 `PocketMotion`。Haptic 僅在切換不同頂層目的地時發出一次 `SegmentTick`。
- 首頁日期時間由第一張不可編輯卡片連續變形為左上角浮動 pill；右側編輯／個人入口同樣浮在內容上方。頂部不預留 App Bar viewport，內容可捲至系統狀態列；重選首頁重設 grid 捲動，日期卡片同步展開。首頁編輯期間保留手機主導覽與平板 Rail，使編輯與瀏覽維持相同可用寬度；shell 的導航 clearance 不因編輯而改變。編輯模式下方操作列保留可操作的 grid viewport，避免遮住元件或拖曳把手。一般瀏覽模式仍把導航 clearance 留在 scroll extent。
- Selected item 支援水平拖曳：gesture position 僅控制 pill／icon preview，正式 selected semantics 與頁面仍由 navigation state 決定。放手依位置與 velocity 判定並提交一次，取消則回原位；拖曳跨 anchor 的 preview 使用遲滯 `SegmentTick`，release 不重複震動。Tap 保留相鄰 slide／遠距離 fade-through 與 root reselect；子頁仍隱藏 Toolbar。
- 尺寸選擇、裝置驗證與已知限制見 [Floating Navigation 驗證記錄](../design/floating-navigation.md)。

- 新頂層目的地先擴充 `TopLevelDestination` 與 `AppRoute`，不要把 state 藏在 Navigation Bar／Rail Composable。
- 外部入口先轉為 `AppLaunchTarget`；Widget、deep link 與通知不得在 UI 內另建 navigation state。
- 不要在根層、登入頁或成績頁各自用 `BackHandler` 重複攔截 Predictive Back；交由 `NavDisplay`。
- 成績頁的「摘要、科目、分析」是 feature 內 secondary navigation，固定浮在底部主導覽上方，預設收合為三點指示器，點擊展開後顯示分頁名稱與選取狀態，選擇分頁或點擊外側後收合；左右滑動同步更新分頁，各頁保留自己的捲動位置。沒有可顯示的成績時停用切換。沿用 shell 的 compact 訊號淡出／縮小及恢復顯示，隱藏過渡期間隨主導覽列上緣下移。分頁最少 48dp 且隨字體增加高度，其高度及間距加入 feature 內的 LocalNavigationClearance，內容與 Snackbar 同步避讓；Rail 版面同樣固定在內容區底部。
- 成績科目卡片展開時優先顯示頂端，保留系統狀態列及右上操作膠囊的實際高度；整張卡片連同安全間距放得下時，才捲動至底端避開主導覽與成績分頁。卡片過高時對齊頂端，讓使用者往下閱讀。自動定位沿用 feature 的完整底部 clearance；列表原有捲動留白與 Snackbar 避讓不變。
- 課表／成績／校園使用 RootFloatingScaffold，將品牌列與頂部安全間距放進捲動內容，不縮小 viewport；PocketBrand 與首頁共用 SVG 衍生向量、Outfit 與動態色彩規則。右側操作膠囊常駐，按鈕形狀固定。成績在捲動內容頂部顯示學期／考試選擇器，窄螢幕或大字體時上下排列；分頁固定浮在主導覽上方。Guest／restore 保留品牌及個人入口，AuthGate 繼續負責私人資料。
- 摺疊機書本姿勢（垂直且分隔畫面的摺痕）時，首頁與 RootFloatingScaffold 透過 `ui/FoldPosture.kt` 的 `centerOnFold()` 在較寬一側補白，讓內容中線對齊摺痕，偶數欄 grid 與 2×2 方塊的間隙落在摺痕上；任一半小於 280dp、桌面姿勢或完全展開時不調整。姿勢與內外螢幕切換只改排版，路由與捲動狀態保留。

- 頂層切換的 entry transition 為 None；內容透過 `rootBodyMotion()` 使用同一個 NavDisplay AnimatedContent scope，只做輕微位移，不做淡入／淡出，避免新頁背景先遮住舊內容後出現空白；品牌與操作膠囊不參與位移。課表直接在同一個 Compose composition 繪製，另存圖片使用 GraphicsLayer 擷取，不為匯出建立嵌入式 ComposeView，避免切換時等待 View 重新繪製。子頁轉場維持既有 slide／fade。

- 頂層頁使用 `RootSceneStrategy` 保留首頁 composition，避免返回時重建並測量全部可見 widget。隱藏首頁維持 CREATED lifecycle、不放置或繪製內容、不提供 accessibility 子節點及 root reselect callback；其他目的地的返回紀錄不變。首次設定使用獨立的 `OnboardingSceneStrategy`；登入與其他子頁仍交由預設 SceneStrategy。
