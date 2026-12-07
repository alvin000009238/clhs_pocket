package com.clhs.score.shared.app

import com.clhs.score.domain.overview.OverviewWidgetConfig
import com.clhs.score.domain.overview.OverviewWidgetInstance
import com.clhs.score.domain.overview.legacyPersonalCalendarEvent
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PocketPersonalCountdownTest {
    private val dashboard = PocketDashboard
    private val clock = PocketClock(2026, 11, 18, 3, 10 * 60)
    private val legacy = OverviewWidgetInstance.create(
        "countdown", OverviewWidgetConfig.CustomCountdown("畢業旅行", "2026-12-24", "08:30"),
    )
    private val layout = dashboard.layout(listOf(legacy))

    @AfterTest
    fun clearEvents() = dashboard.setPersonalEvents(emptyList())

    @Test
    fun legacyCountdownsMigrateToTheSamePersonalEventIdsAsAndroid() {
        val found = dashboard.legacyCountdowns(layout).single()
        assertEquals(legacy.id, found.widgetId)
        assertEquals(legacy.legacyPersonalCalendarEvent()?.id, found.event.id, "the MD5 name UUID Android assigns")
        assertEquals("畢業旅行", found.event.title)
        assertTrue(!found.event.isAllDay && found.event.endMillis > found.event.startMillis)

        assertEquals(layout, dashboard.migrateCountdowns(layout, emptyList()), "an event that was not imported keeps the countdown")
        val migrated = dashboard.instances(dashboard.migrateCountdowns(layout, listOf(found.event.id))).single()
        assertEquals(OverviewWidgetConfig.PersonalEvent(found.event.id), migrated.config())
        assertTrue(dashboard.legacyCountdowns(dashboard.layout(listOf(migrated))).isEmpty())
    }

    @Test
    fun personalCountdownsReadTheDeviceEvents() {
        val event = dashboard.legacyCountdowns(layout).single().event
        val migrated = dashboard.migrateCountdowns(layout, listOf(event.id))
        fun widget() = dashboard.widgets(migrated, 4, clock, true, emptySet(), emptySet()).single()
        assertEquals(null, widget().countdown, "nothing to count down to before the device hands its events over")
        assertEquals("找不到原本連結的個人行程", widget().summary)

        dashboard.setPersonalEvents(listOf(event))
        assertEquals("畢業旅行", widget().countdown?.title)
        assertEquals(event.id, widget().selectionId)
        assertTrue(dashboard.hasCountdown(migrated, event.id))

        val added = dashboard.addPersonalCountdown(dashboard.layout(emptyList()), event.id)
        assertEquals(OverviewWidgetConfig.PersonalEvent(event.id), dashboard.instances(added).single().config())
        assertEquals(added, dashboard.addPersonalCountdown(added, "not-a-uuid"), "only a personal event id is accepted")
    }
}
