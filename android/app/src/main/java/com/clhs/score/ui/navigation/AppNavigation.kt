@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.clhs.score.ui.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.launch
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavKeySerializer
import androidx.savedstate.compose.serialization.serializers.MutableStateSerializer
import com.clhs.score.ui.FilledRoundedSymbol
import com.clhs.score.ui.OutlinedRoundedSymbol
import com.clhs.score.analytics.AnalyticsScreenNames
import kotlinx.serialization.Serializable

@Immutable
@Serializable
sealed interface AppRoute : NavKey

@Serializable data object OverviewRoute : AppRoute
@Serializable data object ScheduleRoute : AppRoute
@Serializable data object ScheduleCustomizationsRoute : AppRoute
@Serializable data object GradesRoute : AppRoute
@Serializable
data class ScoreSimulatorRoute(
    val focusSubject: String? = null,
    val initialScore: Int? = null,
    val sourceYearValue: String? = null,
    val sourceExamValue: String? = null,
) : AppRoute
@Serializable data class SubjectTrendRoute(
    val initialSubject: String? = null,
    val sourceYearValue: String? = null,
) : AppRoute
@Serializable data class ExamComparisonRoute(
    val baseYearValue: String? = null,
    val baseExamValue: String? = null,
    val targetYearValue: String? = null,
    val targetExamValue: String? = null,
) : AppRoute
@Serializable data object CampusRoute : AppRoute
@Serializable data object CampusSearchRoute : AppRoute
@Immutable
@Serializable
sealed interface PersonalCalendarLaunch {
    @Serializable data object Create : PersonalCalendarLaunch
    @Serializable data class Detail(val id: String) : PersonalCalendarLaunch
}

@Serializable
data class SchoolCalendarRoute(
    val eventId: String? = null,
    val personal: PersonalCalendarLaunch? = null,
    val countdownId: String? = null,
    val stayOnCalendarAfterDetail: Boolean = false,
) : AppRoute
@Serializable data object SchoolAnnouncementsRoute : AppRoute
@Serializable data class SchoolAnnouncementDetailRoute(val id: String, val category: String = "") : AppRoute
@Serializable data object AnnouncementReminderSettingsRoute : AppRoute
@Serializable data object AnnouncementReminderUnitsRoute : AppRoute
@Serializable data object WorkManagerInfoRoute : AppRoute
@Serializable data object BackgroundPauseSettingsRoute : AppRoute
@Serializable data object ScheduleReliabilitySettingsRoute : AppRoute
@Serializable data object CourseNotificationSettingsRoute : AppRoute
@Serializable data object SchoolWebsiteRoute : AppRoute
@Serializable data object PersonalRoute : AppRoute
@Serializable data object GeneralSettingsRoute : AppRoute
@Serializable data object AttendanceRoute : AppRoute
@Serializable data object MeritRoute : AppRoute
@Serializable data object SettingsTransferRoute : AppRoute
@Serializable data object UsageStatisticsRoute : AppRoute
@Serializable data object OpenSourceLicensesRoute : AppRoute
@Serializable data object DeveloperSettingsRoute : AppRoute
@Serializable data object WebViewLoginRoute : AppRoute
@Serializable data object WelcomeRoute : AppRoute
@Serializable data object AppearanceRoute : AppRoute
@Serializable data object PermissionsRoute : AppRoute
@Serializable data object AccountRoute : AppRoute

@Immutable
sealed interface AppLaunchTarget {
    data object Schedule : AppLaunchTarget
    data class GradeExam(val yearValue: String, val examValue: String) : AppLaunchTarget
    data class Announcement(val id: String, val category: String = "") : AppLaunchTarget
    data object Announcements : AppLaunchTarget
}

enum class TopLevelDestination(
    val route: AppRoute,
    val label: String,
    val icon: String,
) {
    Overview(OverviewRoute, "首頁", "home"),
    Schedule(ScheduleRoute, "課表", "calendar_view_week"),
    Grades(GradesRoute, "成績", "bar_chart"),
    Campus(CampusRoute, "校園", "school"),
}

enum class AuthRequirement { Public, Session }

fun AppRoute.authRequirement(): AuthRequirement = when (this) {
    ScheduleRoute,
    ScheduleCustomizationsRoute,
    CourseNotificationSettingsRoute,
    GradesRoute,
    is ScoreSimulatorRoute,
    is SubjectTrendRoute,
    is ExamComparisonRoute,
    SchoolWebsiteRoute,
    AttendanceRoute,
    MeritRoute,
    -> AuthRequirement.Session
    OverviewRoute,
    CampusRoute,
    CampusSearchRoute,
    is SchoolCalendarRoute,
    SchoolAnnouncementsRoute,
    is SchoolAnnouncementDetailRoute,
    PersonalRoute,
    GeneralSettingsRoute,
    AnnouncementReminderSettingsRoute,
    AnnouncementReminderUnitsRoute,
    BackgroundPauseSettingsRoute,
    ScheduleReliabilitySettingsRoute,
    WorkManagerInfoRoute,
    SettingsTransferRoute,
    UsageStatisticsRoute,
    OpenSourceLicensesRoute,
    DeveloperSettingsRoute,
    WebViewLoginRoute,
    WelcomeRoute,
    AppearanceRoute,
    PermissionsRoute,
    AccountRoute,
    -> AuthRequirement.Public
}

internal fun AppRoute.analyticsScreenName(): String = when (this) {
    OverviewRoute -> AnalyticsScreenNames.OVERVIEW
    ScheduleRoute -> AnalyticsScreenNames.SCHEDULE
    ScheduleCustomizationsRoute -> AnalyticsScreenNames.SCHEDULE_CUSTOMIZATIONS
    GradesRoute -> AnalyticsScreenNames.GRADES
    is ScoreSimulatorRoute -> AnalyticsScreenNames.SCORE_SIMULATOR
    is SubjectTrendRoute -> AnalyticsScreenNames.SUBJECT_TREND
    is ExamComparisonRoute -> AnalyticsScreenNames.EXAM_COMPARISON
    CampusRoute -> AnalyticsScreenNames.CAMPUS
    CampusSearchRoute -> AnalyticsScreenNames.CAMPUS_SEARCH
    is SchoolCalendarRoute -> AnalyticsScreenNames.SCHOOL_CALENDAR
    SchoolAnnouncementsRoute -> AnalyticsScreenNames.SCHOOL_ANNOUNCEMENTS
    is SchoolAnnouncementDetailRoute -> AnalyticsScreenNames.SCHOOL_ANNOUNCEMENT_DETAIL
    AnnouncementReminderSettingsRoute -> AnalyticsScreenNames.ANNOUNCEMENT_REMINDER_SETTINGS
    AnnouncementReminderUnitsRoute -> AnalyticsScreenNames.ANNOUNCEMENT_REMINDER_UNITS
    WorkManagerInfoRoute -> AnalyticsScreenNames.WORK_MANAGER_INFO
    BackgroundPauseSettingsRoute -> AnalyticsScreenNames.BACKGROUND_PAUSE_SETTINGS
    ScheduleReliabilitySettingsRoute -> AnalyticsScreenNames.SCHEDULE_RELIABILITY_SETTINGS
    CourseNotificationSettingsRoute -> AnalyticsScreenNames.COURSE_NOTIFICATION_SETTINGS
    SchoolWebsiteRoute -> AnalyticsScreenNames.SCHOOL_WEBSITE
    PersonalRoute, GeneralSettingsRoute -> AnalyticsScreenNames.PERSONAL
    AttendanceRoute -> "attendance_records"
    MeritRoute -> "merit_records"
    SettingsTransferRoute -> AnalyticsScreenNames.SETTINGS_TRANSFER
    UsageStatisticsRoute -> AnalyticsScreenNames.USAGE_STATISTICS
    OpenSourceLicensesRoute -> AnalyticsScreenNames.OPEN_SOURCE_LICENSES
    DeveloperSettingsRoute -> AnalyticsScreenNames.DEVELOPER_SETTINGS
    WebViewLoginRoute -> AnalyticsScreenNames.WEB_VIEW_LOGIN
    WelcomeRoute -> AnalyticsScreenNames.ONBOARDING_WELCOME
    AppearanceRoute -> AnalyticsScreenNames.ONBOARDING_APPEARANCE
    PermissionsRoute -> AnalyticsScreenNames.ONBOARDING_PERMISSIONS
    AccountRoute -> AnalyticsScreenNames.ONBOARDING_ACCOUNT
}

internal fun topLevelNavigationType(width: Dp, height: Dp = Dp.Infinity): NavigationSuiteType =
    if (width < 600.dp && height >= 480.dp) NavigationSuiteType.ShortNavigationBarCompact else NavigationSuiteType.NavigationRail

internal fun entryNavigationClearance(route: NavKey, rootClearance: Dp): Dp =
    if (TopLevelDestination.entries.any { it.route == route }) rootClearance else 0.dp

@Composable
fun rememberAppNavigationState(onboardingRequired: Boolean = false): AppNavigationState {
    val startRoute: NavKey = OverviewRoute
    val initialRoute: NavKey = remember {
        if (onboardingRequired) WelcomeRoute else startRoute
    }
    val topLevelRoutes = remember { TopLevelDestination.entries.map { it.route as NavKey }.toSet() }
    val topLevelRoute = rememberSerializable(
        startRoute,
        topLevelRoutes,
        serializer = MutableStateSerializer(NavKeySerializer()),
    ) {
        mutableStateOf(startRoute)
    }
    val backStacks = topLevelRoutes.associateWith { route ->
        rememberNavBackStack(if (route == startRoute) initialRoute else route)
    }
    return remember(startRoute, topLevelRoute, backStacks) {
        AppNavigationState(startRoute, topLevelRoute, backStacks)
    }
}

@Stable
class AppNavigationState internal constructor(
    val startRoute: NavKey,
    topLevelRoute: MutableState<NavKey>,
    val backStacks: Map<NavKey, NavBackStack<NavKey>>,
) {
    init {
        backStacks.values.forEach { stack ->
            for (index in stack.lastIndex downTo 1) {
                if (stack[index] == PersonalRoute) {
                    if (stack.getOrNull(index + 1) == GeneralSettingsRoute) stack.removeAt(index)
                    else stack[index] = GeneralSettingsRoute
                }
            }
        }
    }

    var topLevelRoute: NavKey by topLevelRoute

    val currentRoute: NavKey
        get() = currentBackStack.last()

    val currentBackStack: NavBackStack<NavKey>
        get() = requireNotNull(backStacks[topLevelRoute]) { "Missing back stack for $topLevelRoute" }

    val stacksInUse: List<NavKey>
        get() = if (topLevelRoute == startRoute) listOf(startRoute) else listOf(startRoute, topLevelRoute)
}

@Stable
class AppNavigator(private val state: AppNavigationState) {
    fun navigate(route: AppRoute) {
        val parent = route.topLevelDestination()
        if (parent != null && parent.route != route) state.topLevelRoute = parent.route
        if (parent?.route == route) {
            selectTopLevel(parent)
        } else {
            val stack = state.currentBackStack
            val existing = when (route) {
                SchoolAnnouncementsRoute -> stack.indexOf(route)
                is SchoolAnnouncementDetailRoute -> stack.indexOfFirst {
                    it is SchoolAnnouncementDetailRoute && it.id == route.id
                }
                else -> if (stack.lastOrNull() == route) stack.lastIndex else -1
            }
            if (existing < 0) stack.add(route)
            else while (stack.lastIndex > existing) stack.removeLastOrNull()
        }
    }

    fun selectTopLevel(destination: TopLevelDestination) {
        if (state.topLevelRoute == destination.route) {
            while (state.currentBackStack.size > 1) state.currentBackStack.removeLastOrNull()
        } else {
            state.topLevelRoute = destination.route
        }
    }

    fun openWebViewLogin() {
        if (state.currentBackStack.lastOrNull() != WebViewLoginRoute) {
            state.currentBackStack.add(WebViewLoginRoute)
        }
    }

    fun popAuthRoutes() {
        while (state.currentBackStack.lastOrNull() == WebViewLoginRoute) {
            state.currentBackStack.removeLastOrNull()
        }
    }

    fun finishOnboarding() {
        val overviewStack = requireNotNull(state.backStacks[OverviewRoute])
        while (overviewStack.isNotEmpty()) overviewStack.removeLastOrNull()
        overviewStack.add(OverviewRoute)
        state.topLevelRoute = OverviewRoute
    }

    fun restartOnboarding() {
        val overviewStack = requireNotNull(state.backStacks[OverviewRoute])
        while (overviewStack.isNotEmpty()) overviewStack.removeLastOrNull()
        overviewStack.add(WelcomeRoute)
        state.topLevelRoute = OverviewRoute
    }

    fun goBack(): Boolean {
        if (state.currentBackStack.size > 1) {
            state.currentBackStack.removeLastOrNull()
            return true
        }
        if (state.topLevelRoute != state.startRoute) {
            state.topLevelRoute = state.startRoute
            return true
        }
        return false
    }
}

private fun AppRoute.topLevelDestination(): TopLevelDestination? = when (this) {
    OverviewRoute -> TopLevelDestination.Overview
    ScheduleRoute, ScheduleCustomizationsRoute, CourseNotificationSettingsRoute ->
        TopLevelDestination.Schedule
    GradesRoute, is ScoreSimulatorRoute, is SubjectTrendRoute, is ExamComparisonRoute -> TopLevelDestination.Grades
    is SchoolCalendarRoute -> if (personal == null && countdownId == null) TopLevelDestination.Campus else TopLevelDestination.Overview
    CampusRoute,
    CampusSearchRoute,
    SchoolAnnouncementsRoute,
    is SchoolAnnouncementDetailRoute,
    SchoolWebsiteRoute,
    AttendanceRoute,
    MeritRoute,
    -> TopLevelDestination.Campus
    PersonalRoute,
    GeneralSettingsRoute,
    AnnouncementReminderSettingsRoute,
    AnnouncementReminderUnitsRoute,
    BackgroundPauseSettingsRoute,
    ScheduleReliabilitySettingsRoute,
    WorkManagerInfoRoute,
    SettingsTransferRoute,
    UsageStatisticsRoute,
    OpenSourceLicensesRoute,
    DeveloperSettingsRoute,
    WebViewLoginRoute,
    WelcomeRoute,
    AppearanceRoute,
    PermissionsRoute,
    AccountRoute,
    -> null
}

internal fun AppRoute.isOnboardingRoute(): Boolean = when (this) {
    WelcomeRoute,
    AppearanceRoute,
    PermissionsRoute,
    AccountRoute,
    -> true
    else -> false
}

@Composable
fun AppNavigationState.toEntries(
    entryProvider: (NavKey) -> NavEntry<NavKey>,
): SnapshotStateList<NavEntry<NavKey>> {
    val saveableDecorator = rememberSaveableStateHolderNavEntryDecorator<NavKey>()
    val viewModelDecorator = rememberViewModelStoreNavEntryDecorator<NavKey>()
    val decorators = remember(saveableDecorator, viewModelDecorator) {
        listOf(saveableDecorator, viewModelDecorator)
    }
    val decoratedEntries = backStacks.mapValues { (parent, stack) ->
        rememberDecoratedNavEntries(stack, decorators) { route ->
            val entry = entryProvider(route)
            // Settings can appear in several stacks at once.
            NavEntry(route, contentKey = "$parent:${entry.contentKey}", metadata = entry.metadata +
                if (TopLevelDestination.entries.any { it.route == route }) mapOf(RootSceneDestinationKey to route)
                else emptyMap()) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalNavigationClearance provides entryNavigationClearance(route, LocalRootNavigationClearance.current),
                ) {
                    entry.Content()
                }
            }
        }
    }
    val flatEntries = stacksInUse.flatMap { decoratedEntries[it].orEmpty() }
    val result = remember { mutableStateListOf<NavEntry<NavKey>>() }
    if (result.size != flatEntries.size || result.indices.any { result[it] != flatEntries[it] }) {
        result.clear()
        result.addAll(flatEntries)
    }
    return result
}

@Composable
fun AuthenticatedAppShell(
    navigationState: AppNavigationState,
    navigator: AppNavigator,
    unreadAnnouncementCount: Int = 0,
    content: @Composable () -> Unit,
) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val rootReselect = remember { RootReselect() }
    val route = navigationState.currentRoute
    var compact by remember(route) { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scrollConnection = remember(route, density) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            var distance = 0f
            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
            ): androidx.compose.ui.geometry.Offset {
                if (source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput && consumed.y != 0f) {
                    if (distance * consumed.y < 0) distance = 0f
                    distance += consumed.y
                    if (kotlin.math.abs(distance) > with(density) { 12.dp.toPx() }) {
                        compact = distance < 0
                        distance = 0f
                    }
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    BoxWithConstraints {
        val showNavigation = TopLevelDestination.entries.any { it.route == route }
        val rail = topLevelNavigationType(maxWidth, maxHeight) == NavigationSuiteType.NavigationRail
        val imeVisible = androidx.compose.foundation.layout.WindowInsets.isImeVisible
        val rootClearance = if (rail) 0.dp else PocketNavigationLayout.clearance
        val clearance = if (showNavigation && !rail && !imeVisible) PocketNavigationLayout.clearance else 0.dp
        fun select(destination: TopLevelDestination, withHaptic: Boolean = true) {
            if (navigationState.topLevelRoute != destination.route) {
                if (withHaptic) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                navigator.selectTopLevel(destination)
            } else if (navigationState.currentBackStack.size > 1) {
                navigator.selectTopLevel(destination)
            } else {
                scope.launch { rootReselect.scrollToTop?.invoke() }
            }
            compact = false
        }
        androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
            if (showNavigation && rail) {
                androidx.compose.material3.NavigationRail(
                    modifier = Modifier.fillMaxHeight(), containerColor = Color.Transparent,
                ) {
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    TopLevelDestination.entries.forEach { destination ->
                        val selected = navigationState.topLevelRoute == destination.route
                        NavigationRailItem(
                            selected = selected, onClick = { select(destination) },
                            modifier = Modifier.semantics {
                                contentDescription = destination.label
                                if (destination == TopLevelDestination.Campus && unreadAnnouncementCount > 0) {
                                    stateDescription = "有未讀內容"
                                }
                            },
                            icon = { TopLevelIcon(destination, selected, unreadAnnouncementCount) },
                            label = { Text(destination.label) },
                        )
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
            androidx.compose.foundation.layout.Box(
                Modifier.weight(1f).fillMaxHeight().nestedScroll(scrollConnection),
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalNavigationClearance provides clearance,
                    LocalRootNavigationClearance provides rootClearance,
                    LocalNavigationCompact provides compact,
                    LocalExpandNavigation provides { compact = false },
                    LocalNavigationScrollConnection provides scrollConnection,
                    LocalRootReselect provides if (navigationState.currentBackStack.size == 1) rootReselect else null,
                ) { content() }
                com.clhs.score.ui.PocketFloatingShadowAnimatedVisibility(
                    visible = showNavigation && !rail && !imeVisible,
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                        .padding(horizontal = PocketNavigationLayout.edgePadding)
                        .padding(bottom = PocketNavigationLayout.bottomOffset),
                    enter = androidx.compose.animation.fadeIn(com.clhs.score.ui.theme.PocketMotion.stateChange()) +
                        androidx.compose.animation.slideInVertically(com.clhs.score.ui.theme.PocketMotion.selection()) { it / 2 },
                    exit = androidx.compose.animation.fadeOut(com.clhs.score.ui.theme.PocketMotion.microVisualState()) +
                        androidx.compose.animation.slideOutVertically(com.clhs.score.ui.theme.PocketMotion.selection()) { it / 2 },
                ) {
                    PocketFloatingNavigation(
                        destinations = TopLevelDestination.entries,
                        selected = TopLevelDestination.entries.first { navigationState.topLevelRoute == it.route },
                        hasUnread = unreadAnnouncementCount > 0, compact = compact,
                        onSelect = { select(it) }, onDragSelect = { select(it, withHaptic = false) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TopLevelIcon(destination: TopLevelDestination, selected: Boolean, unreadAnnouncementCount: Int) {
    val hasBadge = destination == TopLevelDestination.Campus && unreadAnnouncementCount > 0
    BadgedBox(badge = { if (hasBadge) androidx.compose.material3.Badge(Modifier.clearAndSetSemantics {}) }) {
        if (selected) FilledRoundedSymbol(destination.icon, contentDescription = null)
        else OutlinedRoundedSymbol(destination.icon, contentDescription = null)
    }
}
