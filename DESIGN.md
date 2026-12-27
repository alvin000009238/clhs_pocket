# CLHS Pocket 設計規範

本文件整理 Android App 的視覺與互動規範，供新增或調整畫面時查閱。實作以 [ScoreTheme.kt](android/app/src/main/java/com/clhs/score/ui/theme/ScoreTheme.kt) 和各元件原始碼為準；本文件描述 App，不是網站 CSS token，也不取代功能規格。

## 設計原則

CLHS Pocket 是繁體中文校園工具，讓學生快速掌握課表、成績與校園資訊。介面使用 Material 3 Expressive，以清楚的主次、tonal surface 與短文案組織內容。摘要可以使用 Hero；密集資訊依內容分組，避免每筆資料都做成大型卡片。

優先用操作元件、狀態與即時結果表達流程。避免常駐教學段落與重複通知；限制和錯誤只在相關操作時呈現。使用者可以透過文字、數字或圖示辨認狀態，不以顏色作為唯一提示。

## 色彩與主題

根主題為 `MaterialExpressiveTheme`，預設使用 `MotionScheme.expressive()`。支援跟隨系統、淺色、深色；Android 12 以上可選動態色彩，深色模式可套用 AMOLED 黑底。元件讀取 `MaterialTheme.colorScheme`，不要在畫面複製色碼。

下表列出未啟用動態色彩時的基礎值：

| Role | Light | Dark |
| --- | --- | --- |
| primary / onPrimary | `#36618E` / `#FFFFFF` | `#A0CAFD` / `#003258` |
| primaryContainer / onPrimaryContainer | `#D1E4FF` / `#194975` | `#194975` / `#D1E4FF` |
| secondary | `#535F70` | `#BBC7DB` |
| tertiary | `#6B5778` | `#D6BEE4` |
| background / surface | `#F8F9FF` | `#111418` |
| surfaceContainerLow | `#F2F3FA` | `#191C20` |
| surfaceContainer | `#ECEEF4` | `#1D2024` |
| surfaceContainerHigh | `#E6E8EE` | `#272A2F` |
| onSurface / onSurfaceVariant | `#191C20` / `#43474E` | `#E1E2E8` / `#C3C7CF` |
| outlineVariant | `#C3C7CF` | `#43474E` |

AMOLED 模式將 background、surface、surfaceDim 與 surfaceContainerLowest 設為黑色；surfaceContainerLow、surfaceContainer、surfaceContainerHigh、surfaceContainerHighest 分別使用 `#050505`、`#0A0A0A`、`#141414`、`#1E1E1E`。深色動態色彩也套用這組表面覆寫。

成績的語意色由 `ScoreTheme.semanticColors` 提供，並與動態色彩分開：

| 語意 | Light | Dark |
| --- | --- | --- |
| positive | `#126738` | `#81C995` |
| negative | `#BA1A1A` | `#FFB4AB` |
| warning | `#946C00` | `#FDE293` |
| neutral | `#6B7280` | `#9CA3AF` |

以 primary 表達選取與主要操作，以 surface container 層級區分內容群組。課表差異使用 tertiary container；科目色沿用課表配色與使用者偏好。選項圖示容器例外由 `ui/PocketOptionIcon.kt` 集中維護依圖示語意對應的 `PocketOptionIconTone` 淺／深色固定 tonal 色票（未指定或未對應時回退至 `primaryContainer`／`onPrimaryContainer`），畫面端不另行複製色碼。首頁天氣、成績摘要與校園公告主卡可使用 `ui/theme/PocketMeshBackground.kt` 的靜態 `MeshGradientPainter`；密集資料列使用純色表面。Mesh gradient 使用低強度 primary／tertiary container 混色，隨主題更新並快取，不加常駐動畫，也不改變元件尺寸。

## 字型、間距與圖示

### 字型

- 文字使用 `MaterialTheme.typography` 的 display、headline、title、body、label roles；根主題套用 `PocketTypography`。
- display、headline、titleLarge（含 emphasized）使用封裝的 Huninn 粉圓，適用頁名、區塊標題與主要數值。titleMedium／Small、body、label 維持 Material 預設，方便掃讀公告、課表與設定。
- Huninn 使用 Google Fonts Regular 完整字符集，OFL 授權隨 App 封裝並列於開放原始碼授權頁。此字型只有原生 Regular 字重，停用合成粗體；用字級與字型建立層級，罕見缺字交由 Android fallback 處理。
- `CLHS Pocket`／`Pocket` 品牌字樣使用 Outfit Bold 700 subset；它只包含品牌所需字元，不用於其他文案或數字。
- 對齊用數字（例如成績）使用 `fontFeatureSettings = "tnum"`。這是個別樣式，不是全 App 預設。
- 中文標題字距為 0sp。沿用 Material 字級與行高，尊重系統字體縮放。

### 尺寸與形狀

Android 介面使用 dp 表示間距與形狀、sp 表示字級。常見內距為 12、16、20、24dp，依既有元件調整，不另建 px 或 rem token。

| `MaterialTheme.shapes` | 圓角 |
| --- | --- |
| extraSmall | 8dp |
| small | 12dp |
| medium | 16dp |
| large | 24dp |
| extraLarge | 28dp |
| largeIncreased | 32dp |

一般容器使用對應的 shape role。圖表、課表格與 Glance Widget 可依資料幾何使用較小圓角。按鈕和切換元件沿用 Material 3 `shapes()`／`toggleableShapes()`；互動範圍至少 48dp。首頁編輯、個人、完成與新增元件入口使用固定形狀，按壓時保留 ripple 與既有觸覺回饋，不做形狀變換。

圖示使用 [SymbolWrapper.kt](android/app/src/main/java/com/clhs/score/ui/SymbolWrapper.kt) 的 Rounded Material Symbols subset。新增 ligature 時更新並執行 [generate_material_symbol_subset.py](android/scripts/generate_material_symbol_subset.py)，同步產生 outline／filled 字型。首頁 Logo 使用由 `docs/public/logo.svg` 原始 path 與 viewBox 轉換的 `clhs_pocket_logo.xml`，按實際尺寸繪製；不要放大帶有安全區留白的 launcher foreground。

## 頁面骨架與版面

### 導覽與工具列

App 頂層依序為「首頁、課表、成績、校園」。手機直向使用 icon-only Floating Navigation Toolbar；寬度達 600dp 或可用高度不足 480dp 時使用 Navigation Rail。個人入口位於頂層頁右上角。

四個目的地各自保留 back stack。頂層導覽只在四個 root 顯示；重按目前目的地回到捲動頂端。登入、設定及其他子頁共用 Navigation 3 `NavDisplay`，隱藏頂層導覽並取消子頁的 overlay clearance；背景 root 保留依目前視窗計算的導航空間，避免 push／pop 時課表伸縮。手機 IME 顯示時也隱藏 floating toolbar，root 幾何空間不隨顯隱改變。

首頁以 Logo 與 Pocket 品牌列、大型日期時間卡片起始；捲動後由左上角日期時間膠囊接替。課表、成績、校園不顯示頁名，以品牌列起始並隨內容捲動離開。頂層工具膠囊使用 `onSurfaceVariant` 圖示色，浮動控制項使用 `PocketFloatingShadow`。膠囊內的圖示按鈕按壓時維持圓形。狀態列以背景漸層維持可讀性。

所有子頁共用無文字標題的浮動返回列。返回按鈕左距 20dp，位於狀態列下 8dp，觸控範圍為 48dp。返回鍵下方內容與首頁工具膠囊至時間卡片的起始間距一致，為 16dp。`PocketBackButton` 使用 `PocketCircleIconButton`，以 48dp 圓形承載 24dp 圖示，底色使用 `surfaceContainerHigh`，圖示色使用 `onSurfaceVariant`。

一般選擇下拉選單與工具膠囊保留間距；三點操作選單則從觸發按鈕右上角展開並覆蓋膠囊，容器使用 `MaterialTheme.shapes.large`（24dp）圓角與 `surfaceContainerHigh` 底色，內部項目採 8dp 水平內縮與 16dp 同心圓角。公告詳情載入骨架與完成內容使用相同的頂部避讓。浮動導覽與子頁浮動控制項使用單層靜態陰影，模糊半徑 8dp、垂直偏移 2dp、scrim alpha 16%。

### 選擇器、搜尋與底部面板

一般下拉選單使用 `PocketSelectionMenu` 與 `PocketSelectionItem`，保留 Material 的定位、捲動與鍵盤操作。外框採 24dp 圓角與 `surfaceContainerHigh` 底色。項目水平內縮 8dp，最小高度 48dp，按壓及選取範圍採 16dp 圓角。單選列保留右側勾號空間，選取時使用 `secondaryContainer` 與 `onSecondaryContainer`。純操作列省略選取狀態。三點操作選單維持 `PocketOverflowMenu` 的按住拖曳手勢。

學期、考試、科目、月份與公告篩選等選擇入口共用 `PocketPicker`。按鈕最小高度為 48dp，主標籤可換行，課表等需要額外脈絡的入口可加一行輔助文字。展開時箭頭以 `PocketMotion.selection()` 旋轉，按鈕本身提供點擊觸覺回饋，呼叫端避免重複觸發。選取狀態、停用條件與無障礙操作由各功能保留。

底部選擇面板使用 `surfaceContainerLow` 底色，標題與右側操作共用 `PocketSheetHeader`。成績與兩次考試比較共用考試清單，由呼叫端決定是否允許選擇空學期或停用另一側已選的考試。搜尋列共用 `PocketClearSearchButton`，清除文字與收合搜尋維持獨立操作。

### 寬度與系統 inset

首頁、成績、課表與共用 `SubpageLayout` 子頁最大寬度為 1200dp；個人、校園卡片與 Widget 設定為 720dp；首次設定為 520dp。頂部 App Bar 維持全寬，手機浮動導覽有獨立寬度上限。

使用 `widthIn` 時先於 `fillMaxWidth`。已填滿父層的容器要放寬水平限制時，先使用 `wrapContentWidth`。首頁、成績、課表與共用子頁的寬版內容置中；摘要和科目仍單欄上下排列，成績模擬器與折線圖保留各自配置。

內容需正確消化 safeDrawing 與 IME inset。`FloatingSubpageLayout` 的頂部避讓放在捲動內容內，讓 viewport 延伸至狀態列；底部避讓只包含導覽列。搜尋頁消費底部避讓後自行處理 IME，避免重複扣除鍵盤高度。個人與在校紀錄頁不顯示標題，返回與右上操作浮在可捲動內容上方。

## 共用元件與頁面

以下路徑均相對於 `android/app/src/main/java/com/clhs/score/`。

主要區段使用 `PocketSectionTitle`（`titleLargeEmphasized`），設定群組及表單子區段使用緊湊版（`titleMediumEmphasized`）。兩者都提供無障礙標題語意。區段內的簡短空白提示使用 `PocketSectionMessage`，採用 `bodyMedium`、`onSurfaceVariant` 與上下各 12dp 留白。需要重試操作的錯誤訊息保留操作按鈕。

### 設定子頁與資料狀態

設定子頁使用 `ui/PocketPageLayout.kt` 的 `pocketPagePadding`。左右各 16dp，浮動工具列下留 8dp，底部保留系統與導覽避讓及 16dp 留白。內距放在捲動內容中。設定群組間距 20dp，密集資料列間距 12dp。多項通知與排程狀態需要摘要時使用 `SettingsSummary`，採用非對稱摘要圓角及 20dp 內距，搭配狀態文字或開關。次要設定沿用 `SettingsGroup`、`SettingsRow` 與 `SettingsSwitchRow`。

備份與還原、精確鬧鐘兩頁將水平邊距加至 20dp。備份操作使用對稱圓角的中性底色卡片，空間充足時兩個按鈕並排，窄螢幕或大字體改為上下排列。精確鬧鐘的頁名直接置於背景上，一般狀態放在開關下方，待授權或開啟系統設定失敗時才顯示暖色提示卡。點擊提示卡可前往系統設定，與切換開關分開處理。

`ui/PocketContentState.kt` 提供共用狀態元件。初次載入的清單可依內容幾何顯示骨架，已有資料時保留內容並就地顯示更新狀態。局部查詢使用 `PocketLoadingRow` 與 `PocketRetryMessage`。整頁無資料或無法載入時，成績和自訂科目以 `PocketPageMessage` 顯示置中圖示與適用的操作。公告和行事曆需要較長說明或多個操作，使用 `PocketMessageCard`，按鈕垂直排列並填滿可用寬度。

### 首頁

首頁由 `ui/overview/OverviewDashboard.kt`、`OverviewWidgetGrid.kt`、`OverviewWidgetContent.kt`、`OverviewCourseCard.kt` 與 `OverviewScreen.kt` 組成，使用既有多實例 grid 與 editor state，資料取自 `OverviewState`。寬版沿用既有 grid packing 與 Widget 尺寸。可縮放元件的列高從 `OverviewSpacing.rowUnit` 起算，內容需要更多空間時整列一起長高，同列卡片等高，不留大片空白也不裁切。課表摘要整區點擊導向課表，不加重複 CTA 箭頭。

首頁視覺焦點為課程 Hero。天氣、YouBike 與倒數依數值層級區分用途；短版顯示主要資訊，較高版本才增加細節。`PocketVisual` 只共用 Hero 與數值容器兩種形狀。主數字使用 emphasized typography；Outfit subset 不含數字，不用於數值內容。

近期行程與重要公告的標題放在容器外。內容使用官方 `SegmentedListItem` 和 `ListItemDefaults.segmentedShapes()`，列間距 4dp。日期膠囊固定在左欄並依 intrinsic width 保留空間，最小尺寸 52×48dp，水平內距 6dp、垂直 4dp。日期、內容與箭頭相對卡片垂直置中。字體放大時保留分欄，文字自然換行，不放大所有 spacing。公告日期放在左欄，小字只顯示單位，不重複日期或時間；未讀標記與點擊路徑沿用既有 state。

倒數將剩餘時間和事件名稱分行排列，數字與單位共用基線。短版垂直置中，較高版本補充日期。近期行程日期欄顯示起訖日期；全天事件的結束日期扣除 ICS DTEND 排他邊界。課表摘要採原版的狀態、課名與節次／教師／教室排列。上課中顯示課程進度及下一節課。課程與成績異動固定在首頁工具膠囊下方，點卡片可前往對應頁面。有多筆時，首次開啟首頁預設疊合。右下角的「顯示較少」和展開按鈕疊在最後一張卡片上。點「顯示較少」可將卡片疊合，點疊合卡或「+N」可展開。單張可左右滑動收合。滑走通知後，工具膠囊左側才顯示獨立鈴鐺，標示已滑走的數量。點擊即可恢復通知。疊合卡片不會顯示鈴鐺。通知區獨立浮在首頁內容上方，卡片置中並對齊首頁內容欄。卡片底色微透，首頁內容可捲到通知區後方；滑除可越過卡片左右留白，直到畫面邊緣。日期時間卡沿用從大卡過渡到左上角膠囊的動畫。舊版異動元件配置不顯示。課表摘要使用實色 primaryContainer，天氣維持低彩度 mesh，以區分兩者。

YouBike 由使用者新增並選站。2×1 顯示總量與一般／電輔數量；2×2 以兩列呈現總量與車種。零值保留數字，未知數量不補零；停用顯示暫停營運，失敗保留上次數量，來源超過五分鐘標示可能過期。天氣與 YouBike 只在使用者點擊手動更新時，於右上角顯示官方 `LoadingIndicator`；進入頁面、背景及週期更新保持靜默。成功、失敗或離開頁面都結束手動指示器。較高元件使用可用高度分布資訊，避免底部集中留白；觸控範圍至少 48dp。

各首頁資料來源可分別載入、空白或失敗。天氣失敗不覆蓋整頁，也不為填滿版面捏造資料。只有尚無可用資料時顯示局部 Shimmer 骨架，包含天氣、YouBike、初次讀取的課表摘要、等待學校行程的倒數，以及空列表中的行程／公告列。保留已知站名與區塊標題，骨架配合元件尺寸與列表設定。已有資料時的手動或背景更新保留內容；手動更新仍使用右上角 `LoadingIndicator`。骨架使用 `LoadingShimmer` 的時間模型、系統動畫倍率與主題色，只在骨架顯示時運作；無障礙只讀一個載入描述。錯誤使用固定且易懂的文案，不顯示 exception 原文；權限只在使用者主動操作時請求。

首頁 Widget 編輯以 `dashboard_customize` 進入；新增元件位於編輯模式的 `HorizontalFloatingToolbar`。使用既有 grid 調整排列、尺寸與各實例設定。按完成才提交 Room；取消有變更時提供儲存、放棄或繼續編輯。重設與復原只改草稿，儲存失敗保留草稿。多個天氣、YouBike、倒數元件各自保留身份與設定。

拖曳與右下角縮放由 grid viewport 持有手勢，避免 lazy item 換位或改尺寸後重建。一次按住可跨多個位置或來回調整尺寸。拖曳預覽固定使用抓取時寬高；座標只在 placement 階段讀取，避免手指每次移動都重組整個首頁。Grid 列高只保留排列空間，各元件使用自然高度或所選固定高度；小元件不可被同列長內容拉高。

元件依閱讀順序往後排列，後面的元件不回填前方空洞。縮放只推移其後元件，不將原本相鄰元件移到其他區段。舊版回填排版按目前可見順序轉換，完成後才儲存新版順序標記；未儲存草稿和已提交配置分別轉換，取消仍還原已提交配置。拖曳依手勢開始時的落點幾何判定換位，保留穩定區間，避免重排反過來觸發換位或重複震動。小元件拖到列間自動保留一列，沒有「獨立一列」選項；後續元件不可回填到該列之前。第一指抓住元件時，第二指可捲動 viewport；浮動元件仍跟隨第一指，第二指操作期間停用邊緣自動捲動。

拉伸外框以連續像素尺寸跟隨手指；跨越合法尺寸門檻時立即更新草稿、內容與其他元件位置，不等放開才變更。按完成才儲存排列。新增或重新啟用元件後，等 grid 量測新位置再平順捲到元件；取消新增與修改既有設定不改變捲動位置。

天氣來源與授權碼只在首頁天氣元件設定管理，個人頁不提供天氣設定。「中央氣象署」選項的右側提供授權碼入口，直接開啟輸入對話框。沿用 `SettingsViewModel` 驗證與安全儲存；輸入值只保留在對話框記憶體，不寫入元件草稿。驗證與儲存訊息直接顯示在對話框。

### 成績

尚無報表時，考試清單或成績載入失敗的提示與重新整理入口會持續顯示，不隨 Snackbar 消失；開始重試、取得資料或改選無考試學期後清除舊錯誤。

`ui/GradesScreen.kt` 採「成績、分析」雙分頁結構。品牌、考試選擇器與分頁列共用同一個抬頭，橫向切換時留在原位，分頁底線跟隨滑動進度。抬頭隨當前頁面直向捲動，各頁保留自己的捲動位置並支援下拉更新。頂部 tonal 按鈕顯示目前學期與考試，點擊開啟合併學期／考試選單；前後段考用低強調圖示按鈕切換，窄螢幕或大字體時自動分行。成績與對比頁的考試選單以緊湊群組呈現同一學期的選項，每列至少 48dp，學期間保留較大留白。

「成績」以主色卡顯示加權平均與總分，第三色卡顯示班排、類排與百分位。窄畫面或大字體時兩張卡改為上下排列。未及格科數放在各科成績標題下方，與上次考試的差異和學分確認放在摘要卡下方；兩張摘要卡使用相同的對稱圓角，對比與學分確認各用帶底色的操作列。各科以低強調色的可按壓群組列呈現，成績與班均靠右對齊，缺考、作弊與未及格以文字標明。篩選與排序從各科標題旁開啟，套用後顯示選擇結果。「較上次進步最多」排序一併列出進步分數。點開單科詳情（`ui/SubjectDetailSheet.kt`）可查學分、班／年級排名、五標、分布及上次成績，並前往走勢或模擬器。分布只強調自己的級距，窄畫面或大字體下改用水平列。

「分析」分頁（`ui/GradesAnalysisTab.kt`）先呈現本學期加權平均走勢，並在同區提供歷次走勢、成績模擬器與兩次段考對比入口。走勢卡使用 tertiary container 與按壓變形。各科相對表現用 標準分數（無標準差時用班均差）顯示，以 0 為基準；工具入口沿用設定頁的緊湊選項列，保留對比功能的停用狀態，提分試算卡只顯示科目、目標與達標後的平均增幅，點卡可開啟分數模擬。學分待確認時在區塊標題旁提供設定入口。考卷難度採靜態色卡。歷次走勢圖預設開啟總覽趨勢避免冷啟動空白，支援多維度切換（總覽、原始分、班均差、標準分數、班排%、校排%）、固定左側 Y 軸、預設對齊最新段考、依科目群組選擇與統計摘要。圖例用圓角科目按鈕切換強調狀態，與圖表之間保留 10dp。

兩次段考對比的基準與對照色卡同時顯示考試名稱與平均分，點卡換考試。加權平均差值與對調入口放在卡片上方，班排與類排變化放在卡片下方。各科使用分數和班均差表達相對變動，科名不一致時以文字補充基準科名。

成績模擬器摘要固定在底部，以「原始平均 → 模擬平均」、變化量與總分文字呈現調整結果；學分待確認時提供快速修正入口。頂部直接提供「自由試算、目標反推、自訂採計」模式切換，點擊科目分數可直接輸入數值，未及格的模擬分數以紅色顯示，並提供學分權重影響提示與快速目標按鈕；學分設定與恢復全部收於右上選單。

### 個人、設定與在校紀錄

`ui/GeneralSettingsScreen.kt` 將學生資料與一般設定放在同一個捲動頁面，頂端使用 `ProfileHero` 的旋轉頭像。已登入時，「登出帳號」是「關於」下方的獨立文字按鈕，點選後顯示確認。訪客可從頁首登入。

`ui/GeneralSettingsScreen.kt` 對 Guest 開放，使用 `SettingsSection`、`SettingsGroup`、`SettingsRow` 與 `SettingsSwitchRow`，集中外觀、啟動、通知與排程暫停、使用統計、關於。執行資訊與排程可靠性收合在「進階背景設定」。共用元件是否使用緊湊模式由呼叫端決定。整列保留觸控回饋及右側值；更新狀態放在箭頭左側。開發者選項與桌面課表 Widget 設定沿用同一選項列樣式，保留原有控制與選取語意。

設定與功能入口的選項列共用 `PocketOptionIcon`：44dp medium 圓角語意 tonal 容器（依圖示自動對應 `PocketOptionIconTone`，未對應者回退至 `primaryContainer`）內放置 24dp 圖示，圖示與文字間距 16dp。主文字使用 `titleMediumEmphasized`，說明使用 `bodySmall` 並保留 4dp 行距；列高隨換行增加，不截斷說明。右側值在文字區有足夠空間時與標題同行，空間不足時換行，不擠壓標題或截斷版本資訊；箭頭與載入指示仍留在列尾。停用時，主文字、說明與圖示一致降低強調，開關保留停用與選取語意。設定列及開關列的水平內距皆為 16dp，避免不同 Material 元件預設縮排造成錯位。開關、勾選與箭頭保留各自語意。資料紀錄、搜尋結果、篩選籤與導覽列使用自己的資訊結構。

個人與設定頁、在校紀錄子頁使用 `FloatingSubpageLayout`。返回按鈕浮在捲動內容上方。在校紀錄學期膠囊與內容右緣共用 20dp 內距。下拉更新使用 Expressive `LoadingIndicator`，並提供無障礙自訂動作。

`ui/StudentRecordsScreen.kt` 是登入保護的缺曠與獎懲子頁，最大寬度 720dp。學期控制使用緊湊 tonal 按鈕，概覽使用單一 primaryContainer。缺曠最多呈現三個已提供的官方分類數值；「全部分類」Bottom Sheet 保留所有分類與零值，不以總計替代分類。明細按原始日期分組；可解析的民國或西元完整日期依新至舊排列，無法解析的日期保留原文與所有紀錄。

獎懲頁以「全部／獎勵／懲處」依校方 group 篩選；未知分類仍顯示於「全部」。主列保留事由、類別、數量與發生日期；核定、銷過、學期欄位可按列展開。歷年統計獨立載入並預設收合；展開後顯示可水平捲動的六學期表格，缺值顯示「—」。更新失敗且保留舊資料時明示未更新。重試、工具列更新與下拉更新皆可用；非即時提示放在頁尾。不自行換算功過、總數或出席率。

### 校園、公告與行事曆

行事曆以平面月格與日期標題為主。點按年月可跳至日期，左右滑動可換月。年月標題提供無障礙換月動作。選定日期離開今天時顯示回今天。日期格用跨日線段呈現行程，跨週延續於下一列。每週最多顯示三層，所有日期格預留相同的筆數空間，超出時標示各日剩餘筆數，無障礙標籤提供校方及個人實際筆數。窄螢幕等寬排列七個日期格，保留水平換月與年月跳日。向上拖曳當日行程可展開面板，月格收成所選日期的一週。將行程捲回頂端後往下拖曳可還原整月，日期與星期固定在面板頂端。當日行程面板左滑至後一天，右滑至前一天，月格同步選取並可跨月。日期標題提供無障礙展開、還原與換日動作。日程按日期分組，全天圖示與定時色條共用欄位，時間列於標題下方，以細線分隔同日定時行程，全天卡片靠間距區隔。右上工具列整合搜尋、顯示當日日期的回今天按鈕及檢視切換；換回本月選取今天，其他月份選取一日。個人行程管理收在個人詳情的更多選單。個人詳情的刪除也由更多選單進入，編輯器的關閉與儲存置於頂列。

`ui/HubScreens.kt` 的紫色主卡優先顯示使用者釘選的公告，標示「釘選公告」，取消後顯示學校置頂公告。點選主卡開啟該則消息，閱讀狀態與首頁共用。功能入口沿用設定頁的 `SettingsGroup` 與 `SettingsRow`。公告與行事曆同組，出缺勤與獎懲同組。有未讀公告時，公告圖示右上角顯示紅點，副標顯示未讀則數。全部已讀時，紅點消失，副標顯示「學校最新消息」。缺曠與獎懲資料於進入對應子頁後按需載入。欣河智慧校園平台使用獨立入口。

行事曆清單以日期分段。全天行程使用單一柔和表面，定時行程使用對齊的時間欄。跨日行程在所涵蓋的各日出現，結束於午夜時不占用次日。清單預設定位今天，可連續跨月，跨年日期顯示年份。捲動時上方浮出日期，停下後淡出。新增按鈕從月曆底部日期膠囊動態縮成清單右下圓鈕；月曆帶入選定日期，清單帶入最上方可閱讀日期。

`ui/CampusSearchScreen.kt` 使用緊湊工具列與 M3 填色搜尋列；空白狀態提供快速搜尋，分類 Chips 在同頁切換全部、行事曆與學校公告。行事曆使用日期方塊；公告以日期和單位為次要資訊。相符文字加粗，列表重排沿用 `PocketMotion`。各來源分別載入與重試；公告沿用自動分頁及未讀／置頂排序。

公告與行事曆的右上搜尋按鈕原地向左延展為 48dp 高、最大寬度 560dp 的搜尋框，寬螢幕維持靠右，返回鍵位置不變。收合、鍵盤搜尋與返回會保留關鍵字；有關鍵字時，在可捲動內容頂端顯示可點擊清除的搜尋籤，讓工具列收合後仍能辨識並解除搜尋。搜尋輸入只放在工具列，不另設重複輸入欄或固定搜尋條件橫條；關鍵字變更後，列表回到結果頂端。X 或搜尋籤清除關鍵字；右箭頭收合並保留關鍵字，鍵盤搜尋鍵也只收合。公告收合工具列只保留搜尋與更多；更多選單集中全部已讀、收藏、篩選及提醒。篩選 Bottom Sheet 可各選一個單位與類別；按「套用」才更新列表，關閉不改條件。「重設」只將草稿恢復為全部，仍須套用；清除關鍵字會保留篩選。選項沿用官網首頁與既有單位快取，更新失敗時提供重試入口。

公告與行事曆使用下拉更新。公告列表接近尾端時自動載入下一頁，不提供「載入更多」按鈕，也不加入來源摘要卡、獨立更新按鈕或更新時間。公告依未讀、置頂、一般排序，列表與首頁個別公告顯示紅色「未讀」標籤。成功載入詳情，或成功啟動外部連結 Intent 後，才寫入已讀。閱讀狀態由 Room 保存，與公告提醒開關及通知基準獨立；校園入口及導覽 Badge 共用 Room 未讀集合。

公告詳情以標題開頭，類別與發布資訊放在同一區，並以細線銜接內文。原文含表格時，在內文前提供「查看完整表格」入口，可直接開啟官網原文。標題、發布資訊與內文共用可捲動的選取區域，捲動時保留選取，內文連結可點擊開啟。右上膠囊提供收藏、分享公告原文網址及查看原文。已收藏時，收藏按鈕左側顯示釘選按鈕；釘選或取消會顯示提示，取消收藏也會一併取消該則公告的釘選。載入骨架沿用相同順序。圖片接在內文後方，附件集中在同一個圓角清單。

「全部已讀」只更新點擊時已知未讀 key 的快照，處理期間新發現的公告不受影響。沒有未讀、閱讀狀態不可用或處理中時停用。儲存失敗保留狀態並提示；讀取失敗不視為全部已讀。更新可用時，帳號入口顯示低干擾 Badge；自動檢查不彈窗、不跳頁。全部已讀完成後回到列表頂端，避免未讀排序改變時跳至下方。從首頁定位行程時，連同該日日期標題一起定位。

### 課表與背景設定

`ui/schedule/ScheduleScreen.kt`、`ScheduleCustomizationsScreen.kt` 沿用 grid、科目色、調課語意與個人偏好。課表頁不顯示 Pocket Logo 或頁名，頂部保留更新、更多與帳號入口；資料類型以左上選單選擇；日／週顯示統一使用單一視圖圖示按鈕，固定在週次操作列右側；日期旁顯示學校提供的第幾週，空間不足時日期與週數可換行，切換按鈕不另占一列。點擊週日期範圍回到目前課表。週課表以日期範圍搭配前後週及回到目前操作，學期類型由左上選單標示，不另顯示固定安排說明列。日視圖預設聚焦平日，僅在有排課時加入週末；單日課程以 tonal 分組清單呈現，左側節次與起訖時間、右側科目與教師／教室；一般課程以細分隔線區分，異動與上課中才強調背景，週視圖維持五欄資訊密度；一般手機優先完整顯示五欄，同一次量測先扣除實際頁首、表頭、安全區、導覽避讓與 16dp 底部間距，再將剩餘高度平均分配給節次；列高以 56dp 與內容最低高度為下限，空間充裕時最多拉伸至 80dp，內容本身超過上限仍優先顯示並可捲動，不以繪製後尺寸回寫重排；週格最低高度依實際課名換行與連堂教室保留。整週未使用的第八節不占空白列，但有課程或異動時仍保留；極窄螢幕與大字體可水平捲動完整網格。日視圖連堂逐節獨立呈現，週視圖仍合併。日、週課程格內皆不顯示已結束、上課中、加課、停課或調課小標籤，保留背景、邊框、刪除線及無障礙狀態描述，日視圖仍顯示教師與教室；學期固定安排不因大字體一律拆分控制列；短高度視窗將星期、日期與異動提示放在同一橫列，保留課程的垂直空間。異動以 tertiaryContainer 表示，完整類型於詳情及無障礙描述提供，當前課程另加邊框，已結束課程僅降低文字與科目標記強度。週視圖使用 surfaceContainerLow 的 18dp 圓角面板與 6dp 內距，每節課程是 12dp 同心圓角的 surfaceContainerHigh 卡片，格間距 4dp、午休前加大為 10dp，空堂不畫卡片也不畫格線；連堂合併為一張卡片。今日以表頭日期數字周圍的 primaryContainer 小圓底標示，星期文字與其他欄位一致。每欄寬度達 104dp 時單堂也顯示教室。摺疊機書本姿勢時，透過 `separatingVerticalHingeCenterX()` 調整左右兩側的欄寬，讓摺痕落在兩天之間的間距；任一欄窄於平均寬度 85% 時維持等寬。科目色使用頂部短標記，課名以固定 labelMedium 12sp 自然平衡換行並水平置中。週視圖異動僅以 tertiaryContainer、停課刪除線等樣式表示，上課中外框可疊加；格內不顯示上課中、調課、停課或加課小字，完整狀態保留於詳情與無障礙描述。今日標記僅限實際 CURRENT_WEEK 日期，表頭日期只顯示日數；學期不標記今日。週次為無底色的 48dp 操作列，學期模式省略固定安排圖示及文字。時間欄顯示節次及上下課時間，日視圖同樣維持完整起訖。自訂科目清單以 FloatingSubpageLayout 鋪滿頁面，頂部避讓放在 LazyColumn 的 contentPadding，捲動內容可延伸至浮動按鈕後方。學期／週課表共用控制列與日期槽高度，日／週視圖皆保留相同位置的切換按鈕。課程詳情直接完整展開，以科目名稱、教師及教室為主，不顯示日期時間摘要、科目裝飾色條及原科目名稱；編輯沿用既有流程；異動比較面板只保留異動類型與前後課程，不顯示日期、星期、節次及時間；內容可垂直捲動，確保橫向及大字體仍可閱讀。

`ui/schedule/CourseNotificationSettingsScreen.kt` 從課表更多選單進入，使用者可在頁面啟用當前課程通知、查看說明、通知權限與排程可靠性入口。排程暫停設定由一般設定的「通知與提醒」進入，Guest 可用；共用每日開關與 Material 時間輸入對話框，支援跨午夜。切換開關或確認時間後立即儲存；時間列使用低強調色。起訖相同時不能確認，儲存失敗時保留選擇供重試。

`ui/ScheduleReliabilitySettingsScreen.kt` 正常時只顯示簡短狀態與設定群組，不保留完成進度。待授權時才突出系統設定列；舊版 Android 省略授權列。電池最佳化收合於選用進階項目，不影響完成狀態。開啟設定失敗時顯示手動路徑，其他說明放入 Bottom Sheet。

`ui/SettingsTransferScreen.kt` 從開發者選項進入，主要畫面提供儲存備份與從檔案還原；JSON 編輯與複製收合於進階列。讀入檔案後直接顯示取代確認，使用者仍可選擇是否將科目套用至目前帳號。

## 互動、狀態與動效

### 登入與載入狀態

Guest 可使用公開內容與設定。私人內容由 `AuthGate` 顯示登入入口；登入成功後回到原目的地，不切換另一套 App shell。Welcome、外觀、權限與帳號是首次設定頁，期間隱藏頂層導覽。登入使用 WebView route，不用通用 Modal。

`AuthGate` 還原時先顯示中性 placeholder，約 300ms 後才顯示 loading；公開資訊維持可用。沒有 session 時才顯示登入提示。首頁各資料來源可分別載入、空白或失敗，避免單一來源錯誤覆蓋整頁。已有資料時背景更新保留內容；錯誤不顯示 exception 原文。權限只在使用者主動操作時請求。

### 動作回饋與轉場

觸覺回饋使用 `ui/InteractionHaptics.kt` 與 Compose `LocalHapticFeedback`，沿用系統設定。主要導覽、分頁／課表範圍選擇、個人與設定入口、手動更新使用輕量 tick；開關使用開／關回饋；首頁排序在開始拖曳與跨越位置時回饋。只在使用者操作 callback 觸發，不對重組、背景更新或一般捲動震動；保留既有長按回饋，避免重複觸發。

`AppNavigationMotion.kt` 集中管理導覽轉場。頂層 entry 不做整頁淡入或縮放，品牌列與操作膠囊保持穩定；內容從第一個繪製幀完整可見，透過同一個 NavDisplay scope 輕微向上進場，不做透明度轉場。各頂層頁面保留自己的捲動位置。子頁進入位移為寬度的 1/12，父頁退出位移為 1/24，並加上 fade。語意 motion 由 `ui/theme/PocketMotion.kt` 取自 root `MotionScheme.expressive()`。Predictive Back 由 NavDisplay 管理；不要在畫面另外加入返回攔截或固定毫秒動畫。

自訂 UI 使用 `PocketMotion` 語意 token：effects 用於不改變 geometry 的透明度或顏色，spatial 用於位置、尺寸與展開。一般 UI 不在 feature code 自訂 tween／spring；既有課程詳情展開 timing 集中保留。倒數、進度與 shimmer 等時間語意動畫維持 domain-specific。自訂元件使用 App root 的 Expressive motion；Material 元件沿用同一 theme，不重複包裝動畫。動畫尊重 Android 系統 animation scale，不另設 App-level Reduce Motion 偏好。

個人卡片的帳號形狀約 20 秒旋轉一圈。點擊形狀依序切換 Material 形狀並反轉方向，中央圖示保持正向。形狀由 `SettingsRepository` 寫入 `app_settings`，重開 App 後保留；儲存失敗時沿用原形狀並提示重試。索引 0–3 固定對應 Cookie9Sided、Clover4Leaf、Sunny、SoftBurst；旋轉方向依索引奇偶還原。連續旋轉使用等速動畫，遵守系統 animation scale，頁面不在前景時暫停。

保留圖示無障礙描述、toggle 語意與數字上下文。獨立 Activity 使用 edge-to-edge；內容正確消化 safeDrawing／IME inset。WebView loading 遮罩不得蓋住可操作工具列。

## Glance Widget

[ScheduleWidget.kt](android/app/src/main/java/com/clhs/score/widget/ScheduleWidget.kt) 使用 Glance 官方 Scaffold，無法直接套用 Compose MaterialExpressiveTheme；維持相同色彩與資訊層級。

- 高度小於 160dp 時只顯示上課中或下一節；寬度小於 220dp 時隱藏教師、地點與週次；高度至少 260dp 才顯示已下課區塊。
- 預設大小為 4×3，可縮至約 3×2。設定預覽沿用該 Widget 的尺寸、快照與偏好。
- RemoteViews 每個條件分支都明確設定 background 與 cornerRadius，避免重用時殘留樣式。
- `schedule_widget_preview.png` 只能由真實 Glance RemoteViews 產生。使用者明確要求裝置操作後，執行 `python android/scripts/generate_schedule_widget_preview.py`；不要手繪或以生成圖片取代。

## 開發與驗證

新增畫面前先找本文件中的同類頁面，再沿用現有 theme、state、元件與 [FakeData.kt](android/app/src/main/java/com/clhs/score/data/FakeData.kt)。不要新增平行 theme、導覽或硬編展示資料。Compose 預覽入口見 [ScorePreviews.kt](android/app/src/main/java/com/clhs/score/ui/ScorePreviews.kt)。依 [測試策略](docs/development/testing.md) 選擇本機檢查；預覽無法驗證互動、生命週期或平台行為時，再做裝置驗證。本文只描述實作規範，不代表已完成裝置視覺驗收。

### 首頁資訊節奏

首頁以 `OverviewSpacing` 集中頁面 16dp、卡片間 10dp、內容 16dp 與區塊 20dp 的基礎間距；密集列內使用 4–8dp。主要數值使用 display／headline，資料標題使用 title，來源與更新狀態使用 bodySmall／label。保留語意色與靜態 mesh；倒數保留 tertiary，交通使用 primary tonal，列表使用低階 surface。

發現新版時，首頁通知面板顯示版本號，訪客也能查看。點擊開啟既有更新對話框，滑除以版本號區分。個人與設定的「關於」保留手動 App 更新入口。

時間卡在窄寬或大字體時改為上下排列。首頁時計按分鐘與事件／倒數顯示邊界更新，資料源更新仍獨立驅動。新建／重設布局包含精簡天氣，讀取既有布局不補插卡片。
課表更新中僅保留右上操作膠囊內的載入指示，不在週次下方另加線性進度條。

課表控制列依內容可用寬度及字體比例降級：窄畫面的模式選單避開右側工具膠囊，日期與週次以完整日期格式預留共同字寬，連同操作按鈕及內距放得下時維持同列，放不下才分行；日選擇按鈕等寬且保留隨字體放大的最小寬度，必要時橫向捲動，日期數字不拆行。

課表日／週切換按鈕採 40dp 視覺尺寸，保留 Material 最小觸控範圍。日期週次區單點回目前週、長按開啟學校週次清單（含載入、空清單、失敗重試）；選週沿用手動瀏覽與既有課表快取。橫向日期文字以基線對齊；日週共用相同外層寬度，避免切換時頁首與控制列水平位移。

單欄子頁由 FloatingSubpageLayout 提供 720dp 閱讀欄的水平留白，捲動容器維持全寬；一般 Column 將留白加在 verticalScroll 之後，LazyColumn 使用 readingContentPadding，讓左右空白也能拖動，背景與浮動工具列維持全寬；科目趨勢圖透過 contentMaxWidth 保留 1200dp。新增子頁預設沿用此限制，需要更寬的資料視覺化才明確覆寫。

## 三點選單手勢

三點操作選單共用 `ui/PocketOverflowMenu.kt`。按下按鈕立即開啟，不等待長按；可持續拖曳，啟用中的項目會顯示底色，放開即執行一次。在原按鈕內放開會保留選單，供後續點選；也可用鍵盤與無障礙服務選取。移到按鈕與選單外放開、停在停用項目或手勢取消時關閉選單且不執行動作。一般年份、班級等選擇下拉選單不套用此手勢。

按下至放開的手勢由原按鈕持有並消耗，以螢幕座標比對 Popup 中可見項目的範圍，避免 IconButton 在結束時重複開啟選單。指標按住時 Popup 不取得焦點，避免中斷原視窗的觸控序列；在原按鈕內放開後恢復 Material 選單的焦點行為。首頁編輯的排序手勢須避開右上角選單按鈕區域。
