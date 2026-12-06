package com.clhs.score.data

val FakeData.appUpdate: UpdateResult.NewVersion
    get() = UpdateResult.NewVersion(
        versionName = "2026.11.26",
        htmlUrl = "https://example.com/releases/2026.11.26",
        apkAsset = null,
        releaseNotes = "改善首頁通知顯示",
    )
