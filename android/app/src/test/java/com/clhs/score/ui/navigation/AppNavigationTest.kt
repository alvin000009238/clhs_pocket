package com.clhs.score.ui.navigation

import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigationTest {
    @Test
    fun personalCalendarOpenedFromOverviewReturnsToOverview() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)
        val schoolCalendar = SchoolCalendarRoute()
        navigator.navigate(schoolCalendar)
        navigator.selectTopLevel(TopLevelDestination.Overview)

        for (launch in listOf(PersonalCalendarLaunch.Create, PersonalCalendarLaunch.Detail("event"))) {
            val route = SchoolCalendarRoute(personal = launch)
            navigator.navigate(route)
            assertEquals(listOf(OverviewRoute, route), state.currentBackStack.toList())
            assertTrue(navigator.goBack())
            assertEquals(OverviewRoute, state.currentRoute)
        }

        navigator.selectTopLevel(TopLevelDestination.Campus)
        assertEquals(schoolCalendar, state.currentRoute)
    }

    @Test
    fun reopeningAnnouncementRoutesReturnsToExistingEntries() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)
        val firstDetail = SchoolAnnouncementDetailRoute("100", "公告")
        navigator.navigate(SchoolAnnouncementsRoute)
        navigator.navigate(firstDetail)
        navigator.navigate(SchoolAnnouncementDetailRoute("200", "公告"))

        navigator.navigate(SchoolAnnouncementDetailRoute("100", ""))
        assertEquals(listOf(CampusRoute, SchoolAnnouncementsRoute, firstDetail), state.currentBackStack.toList())

        navigator.selectTopLevel(TopLevelDestination.Overview)
        navigator.navigate(SchoolAnnouncementsRoute)
        assertEquals(listOf(CampusRoute, SchoolAnnouncementsRoute), state.currentBackStack.toList())
    }

    @Test
    fun pushingAndPoppingSettingsKeepsRootGeometryAndChildHasNoOverlaySpace() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)
        navigator.selectTopLevel(TopLevelDestination.Schedule)
        val clearance = PocketNavigationLayout.clearance
        assertEquals(clearance, entryNavigationClearance(state.currentRoute, clearance))

        navigator.navigate(GeneralSettingsRoute)
        assertEquals(listOf(ScheduleRoute, GeneralSettingsRoute), state.currentBackStack.toList())
        assertEquals(listOf(clearance, 0.dp), state.currentBackStack.map { entryNavigationClearance(it, clearance) })
        navigator.navigate(DeveloperSettingsRoute)
        assertEquals(listOf(clearance, 0.dp, 0.dp), state.currentBackStack.map { entryNavigationClearance(it, clearance) })
        assertTrue(navigator.goBack())
        assertTrue(navigator.goBack())
        assertEquals(clearance, entryNavigationClearance(state.currentRoute, clearance))
    }

    @Test
    fun restoredPersonalStacksOpenOneSettingsPageAndKeepTheirChildren() {
        val state = navigationStateForTest(
            mapOf(
                OverviewRoute to listOf(PersonalRoute),
                ScheduleRoute to listOf(PersonalRoute, GeneralSettingsRoute, DeveloperSettingsRoute),
            ),
        )
        val navigator = AppNavigator(state)
        assertEquals(listOf(OverviewRoute, GeneralSettingsRoute), state.currentBackStack.toList())

        navigator.selectTopLevel(TopLevelDestination.Schedule)
        assertEquals(listOf(ScheduleRoute, GeneralSettingsRoute, DeveloperSettingsRoute), state.currentBackStack.toList())
        assertTrue(navigator.goBack())
        assertEquals(GeneralSettingsRoute, state.currentRoute)
        assertTrue(navigator.goBack())
        assertEquals(ScheduleRoute, state.currentRoute)
    }

    @Test
    fun retainedRootsUseCurrentGeometryAfterResizeAndNavigationSizeChanges() {
        for (destination in TopLevelDestination.entries) {
            for ((width, height, expected) in listOf(
                Triple(390.dp, 844.dp, PocketNavigationLayout.clearance),
                Triple(844.dp, 390.dp, 0.dp),
                Triple(600.dp, 900.dp, 0.dp),
                Triple(390.dp, 844.dp, PocketNavigationLayout.clearance),
            )) {
                val rootClearance = if (topLevelNavigationType(width, height) == NavigationSuiteType.NavigationRail) 0.dp
                    else PocketNavigationLayout.clearance
                assertEquals(expected, entryNavigationClearance(destination.route, rootClearance))
                assertEquals(0.dp, entryNavigationClearance(GeneralSettingsRoute, rootClearance))
            }
            assertEquals(104.dp, entryNavigationClearance(destination.route, 104.dp))
        }
    }

    @Test
    fun topLevelNavigationUsesCompactBarBelow600AndRailFrom600() {
        assertEquals(NavigationSuiteType.ShortNavigationBarCompact, topLevelNavigationType(599.dp))
        assertEquals(NavigationSuiteType.NavigationRail, topLevelNavigationType(600.dp))
    }

    @Test
    fun shortLandscapeUsesRailAndBackDoesNotRewindTabHistory() {
        assertEquals(NavigationSuiteType.NavigationRail, topLevelNavigationType(550.dp, 360.dp))
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)
        navigator.selectTopLevel(TopLevelDestination.Schedule)
        navigator.selectTopLevel(TopLevelDestination.Grades)
        navigator.selectTopLevel(TopLevelDestination.Campus)
        assertTrue(navigator.goBack())
        assertEquals(OverviewRoute, state.currentRoute)
    }

    @Test
    fun topLevelInformationArchitectureStaysInProductOrder() {
        assertEquals(
            listOf("首頁", "課表", "成績", "校園"),
            TopLevelDestination.entries.map(TopLevelDestination::label),
        )
    }

    @Test
    fun topLevelStacksRestoreAndReselectReturnsToRoot() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)

        navigator.navigate(ScoreSimulatorRoute())
        navigator.selectTopLevel(TopLevelDestination.Schedule)
        navigator.selectTopLevel(TopLevelDestination.Grades)

        assertEquals(ScoreSimulatorRoute(), state.currentRoute)

        navigator.selectTopLevel(TopLevelDestination.Grades)

        assertEquals(listOf(GradesRoute), state.currentBackStack.toList())
    }

    @Test
    fun campusDeepDestinationSelectsCampusStack() {
        val detail = SchoolAnnouncementDetailRoute("123", "news")
        for (route in listOf(detail, AttendanceRoute, MeritRoute)) {
            val state = navigationStateForTest()
            val navigator = AppNavigator(state)

            navigator.navigate(route)

            assertEquals(CampusRoute, state.topLevelRoute)
            assertEquals(listOf(CampusRoute, route), state.currentBackStack.toList())
            assertTrue(navigator.goBack())
            assertEquals(CampusRoute, state.currentRoute)
        }
    }

    @Test
    fun schoolWebsiteStackIsRestoredAfterSwitchingTopLevel() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)

        navigator.navigate(SchoolWebsiteRoute)
        navigator.selectTopLevel(TopLevelDestination.Schedule)
        navigator.selectTopLevel(TopLevelDestination.Campus)

        assertEquals(SchoolWebsiteRoute, state.currentRoute)
    }

    @Test
    fun protectedRoutesDeclareSessionRequirementWhilePublicRoutesStayOpen() {
        assertEquals(AuthRequirement.Session, GradesRoute.authRequirement())
        assertEquals(AuthRequirement.Session, ScoreSimulatorRoute("數學").authRequirement())
        assertEquals(AuthRequirement.Session, SubjectTrendRoute("數學").authRequirement())
        assertEquals(AuthRequirement.Session, ExamComparisonRoute().authRequirement())
        assertEquals(AuthRequirement.Session, ScheduleRoute.authRequirement())
        assertEquals(AuthRequirement.Session, SchoolWebsiteRoute.authRequirement())
        assertEquals(AuthRequirement.Public, OverviewRoute.authRequirement())
        assertEquals(AuthRequirement.Public, PersonalRoute.authRequirement())
        assertEquals(AuthRequirement.Public, GeneralSettingsRoute.authRequirement())
        assertEquals(AuthRequirement.Session, AttendanceRoute.authRequirement())
        assertEquals(AuthRequirement.Session, MeritRoute.authRequirement())
        assertEquals(AuthRequirement.Public, SchoolAnnouncementsRoute.authRequirement())
    }

    @Test
    fun loginActionPushesOnlyWebViewAndReturnsToTheOriginalFeatureStack() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)

        navigator.navigate(GradesRoute)
        navigator.openWebViewLogin()

        assertEquals(listOf(GradesRoute, WebViewLoginRoute), state.currentBackStack.toList())

        navigator.popAuthRoutes()

        assertEquals(listOf(GradesRoute), state.currentBackStack.toList())
        assertTrue(state.currentRoute == GradesRoute)
    }

    @Test
    fun finishingOnboardingClearsItsHistoryAndOpensOverview() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)
        val overviewStack = requireNotNull(state.backStacks[OverviewRoute])

        overviewStack.add(AppearanceRoute)
        overviewStack.add(PermissionsRoute)
        overviewStack.add(AccountRoute)
        overviewStack.add(WebViewLoginRoute)

        navigator.finishOnboarding()

        assertEquals(listOf(OverviewRoute), state.currentBackStack.toList())
        assertEquals(OverviewRoute, state.currentRoute)
    }

    @Test
    fun restartingOnboardingReplacesOverviewHistoryWithWelcome() {
        val state = navigationStateForTest()
        val navigator = AppNavigator(state)

        navigator.navigate(GeneralSettingsRoute)
        navigator.navigate(DeveloperSettingsRoute)
        navigator.restartOnboarding()

        assertEquals(listOf(WelcomeRoute), state.currentBackStack.toList())
        assertEquals(OverviewRoute, state.topLevelRoute)
    }

    private fun navigationStateForTest(restoredChildren: Map<NavKey, List<NavKey>> = emptyMap()): AppNavigationState {
        val routes = TopLevelDestination.entries.map { it.route as NavKey }
        val stacks = routes.associateWith { route ->
            NavBackStack(route).apply { addAll(restoredChildren[route].orEmpty()) }
        }
        return AppNavigationState(
            startRoute = OverviewRoute,
            topLevelRoute = mutableStateOf<NavKey>(OverviewRoute),
            backStacks = stacks,
        )
    }
}
