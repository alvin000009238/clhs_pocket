package com.clhs.score.viewmodel

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.clhs.score.data.AppSettings
import com.clhs.score.data.SettingsRepository
import com.clhs.score.data.UpdateChecker
import com.clhs.score.data.UpdateResult
import com.clhs.score.data.UpdateApkDownloader
import com.clhs.score.notifications.NotificationTopicManager
import com.clhs.score.notifications.TopicSubscriptionClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelUpdateCheckTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun automaticCheckIsDueOnlyAfterTwelveHours() {
        val now = 100_000_000L

        assertTrue(isAutomaticUpdateCheckDue(0L, now))
        assertFalse(isAutomaticUpdateCheckDue(now - 12 * 60 * 60 * 1_000L + 1L, now))
        assertTrue(isAutomaticUpdateCheckDue(now - 12 * 60 * 60 * 1_000L, now))
        assertTrue(isAutomaticUpdateCheckDue(now + 1L, now))
    }

    @Test
    fun restoresKnownUpdateAsAvailableAfterViewModelRecreation() = runTest {
        val file = temporaryFolder.newFile("app-settings.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { file },
        )
        val update = UpdateResult.NewVersion(
            versionName = "999.0.0",
            htmlUrl = "https://github.com/alvin000009238/clhs_pocket/releases/tag/v999.0.0",
            apkAsset = null,
            releaseNotes = "修正錯誤",
        )
        SettingsRepository(dataStore).setLastKnownUpdate(update)
        assertEquals(update, SettingsRepository(dataStore).getLastKnownUpdate())

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val viewModel = SettingsViewModel(
                repository = SettingsRepository(dataStore),
                updateChecker = UpdateChecker(),
                updateApkDownloader = UpdateApkDownloader(temporaryFolder.root),
                notificationTopicManager = NotificationTopicManager(NoOpTopicSubscriptionClient),
                initialSettings = AppSettings(),
            )
            try {
                val restoredState = withTimeout(5.seconds) {
                    viewModel.uiState.first { it.updateState is UpdateState.UpdateAvailable }
                }
                assertEquals(UpdateState.UpdateAvailable(update), restoredState.updateState)
            } finally {
                viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun manualCheckRefreshesInsteadOfReturningCachedUpdate() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody(
                        """[{"tag_name":"v0.0.0","html_url":"https://github.com/example/release","draft":false,"prerelease":false,"assets":[]}]""",
                    ),
            )
            val file = temporaryFolder.newFile("manual-update-check.preferences_pb")
            val dataStore = PreferenceDataStoreFactory.create(
                scope = backgroundScope,
                produceFile = { file },
            )
            val repository = SettingsRepository(dataStore)
            repository.setLastKnownUpdate(
                UpdateResult.NewVersion(
                    versionName = "999.0.0",
                    htmlUrl = "https://github.com/alvin000009238/clhs_pocket/releases/tag/v999.0.0",
                    apkAsset = null,
                    releaseNotes = "舊的快取版本",
                ),
            )
            val viewModel = SettingsViewModel(
                repository = repository,
                updateChecker = UpdateChecker(latestReleaseUrl = server.url("/releases").toString()),
                updateApkDownloader = UpdateApkDownloader(temporaryFolder.root),
                notificationTopicManager = NotificationTopicManager(NoOpTopicSubscriptionClient),
                initialSettings = AppSettings(),
            )
            runCurrent()
            viewModel.uiState.first { it.updateState is UpdateState.UpdateAvailable }

            viewModel.checkUpdate()
            runCurrent()
            val request = withContext(Dispatchers.IO) {
                server.takeRequest(5, TimeUnit.SECONDS)
            }
            assertEquals("/releases", request?.path)
        } finally {
            server.shutdown()
        }
    }

    private object NoOpTopicSubscriptionClient : TopicSubscriptionClient {
        override fun subscribe(topic: String) = Unit

        override fun unsubscribe(topic: String) = Unit
    }
}
