package com.avi.mikud.ui.nav

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.ui.screens.AppsScreen
import com.avi.mikud.ui.screens.BackupScreen
import com.avi.mikud.ui.screens.FocusScreen
import com.avi.mikud.ui.screens.GoalsScreen
import com.avi.mikud.ui.screens.HelpScreen
import com.avi.mikud.ui.screens.HomeScreen
import com.avi.mikud.ui.screens.MoreScreen
import com.avi.mikud.ui.screens.OnboardingScreen
import com.avi.mikud.ui.screens.PermissionsScreen
import com.avi.mikud.ui.screens.ProfileEditorScreen
import com.avi.mikud.ui.screens.QuickBlockScreen
import com.avi.mikud.ui.screens.SettingsScreen
import com.avi.mikud.ui.screens.StatsScreen
import com.avi.mikud.ui.screens.StrictScreen

object Routes {
    const val HOME = "home"
    const val PROFILES = "profiles"
    const val STATS = "stats"
    const val MORE = "more"
    const val QUICK = "quick"
    const val EDITOR = "profile/{id}?template={template}"
    fun editor(id: Long, template: String? = null) = "profile/$id" + (template?.let { "?template=$it" } ?: "")
    const val STRICT = "strict"
    const val FOCUS = "focus"
    const val GOALS = "goals"
    const val SETTINGS = "settings"
    const val PERMISSIONS = "permissions"
    const val BACKUP = "backup"
    const val HELP = "help"
    const val APPS = "apps"
    const val TRUST = "trust"
    const val TRUST_PATTERN = "trust?mode={mode}"
    fun trust(mode: String) = "trust?mode=$mode"
    const val PARENT = "parent"
    const val ONBOARDING = "onboarding"
}

private data class Tab(val route: String, val label: Int, val icon: ImageVector)

@Composable
fun AppNav(onboardingDone: Boolean, startAction: String?, onActionHandled: () -> Unit, parentPhone: Boolean = false) {
    val nav = rememberNavController()
    val tabs = listOf(
        Tab(Routes.HOME, R.string.tab_me, Icons.Default.Person),
        Tab(Routes.PARENT, R.string.tab_kids, Icons.Default.FamilyRestroom),
        Tab(Routes.MORE, R.string.tab_more, Icons.Default.MoreHoriz),
    )
    // Chosen once: a role that changes while the app is open (e.g. creating the family) must not rebuild the graph.
    // Set when first setup ends; the start screen then changes, and only after that we go on to the family screen
    // (navigating before would be undone when the start screen changes).
    var setupRole by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val start = androidx.compose.runtime.remember(onboardingDone) {
        if (!onboardingDone) Routes.ONBOARDING
        else if (parentPhone || setupRole == com.avi.mikud.ui.screens.SetupRole.PARENT) Routes.PARENT else Routes.HOME
    }
    LaunchedEffect(onboardingDone, setupRole) {
        val r = setupRole ?: return@LaunchedEffect
        if (!onboardingDone) return@LaunchedEffect
        // Clear the setup screen whatever the graph change kept, open the right tab,
        // then parent → straight into creating the family, child → straight into joining.
        nav.navigate(start) { popUpTo(nav.graph.id) { inclusive = true } }
        if (r != com.avi.mikud.ui.screens.SetupRole.SELF) nav.navigate(Routes.trust(r))
        setupRole = null
    }
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    val go: (String) -> Unit = { nav.navigate(it) }
    val back: () -> Unit = { nav.popBackStack() }

    LaunchedEffect(startAction, onboardingDone) {
        if (!onboardingDone) return@LaunchedEffect
        when (startAction) {
            MainActivity.ACTION_QUICK_BLOCK -> { nav.navigate(Routes.QUICK); onActionHandled() }
            MainActivity.ACTION_FOCUS -> { nav.navigate(Routes.FOCUS); onActionHandled() }
            MainActivity.ACTION_TRUST -> { nav.navigate(Routes.TRUST); onActionHandled() }
            MainActivity.ACTION_ME -> { nav.navigate(Routes.HOME) { launchSingleTop = true }; onActionHandled() }
            MainActivity.ACTION_PARENT -> { nav.navigate(Routes.PARENT) { launchSingleTop = true }; onActionHandled() }
        }
    }

    Scaffold(
        bottomBar = {
            if (current in tabs.map { it.route }) NavigationBar {
                tabs.forEach { t ->
                    NavigationBarItem(
                        selected = current == t.route,
                        onClick = {
                            nav.navigate(t.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true; restoreState = true
                            }
                        },
                        icon = { Icon(t.icon, null) },
                        label = { Text(stringResource(t.label), maxLines = 1, softWrap = false) },
                    )
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = start, modifier = Modifier.padding(bottom = pad.calculateBottomPadding())) {
            composable(Routes.ONBOARDING) { OnboardingScreen(onFinish = { role -> setupRole = role }) }
            composable(Routes.HOME) { com.avi.mikud.ui.screens.MeScreen(go) }
            composable(Routes.STATS) { StatsScreen() }
            composable(Routes.PARENT) { com.avi.mikud.ui.screens.ParentScreen(go) }
            composable(Routes.MORE) { MoreScreen(go) }
            composable(Routes.QUICK) { QuickBlockScreen(back) }
            composable(
                Routes.EDITOR,
                arguments = listOf(
                    navArgument("id") { type = NavType.LongType },
                    navArgument("template") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { ProfileEditorScreen(back) }
            composable(Routes.STRICT) { StrictScreen(back) }
            composable(Routes.FOCUS) { FocusScreen(back) }
            composable(Routes.GOALS) { GoalsScreen(back) }
            composable(Routes.SETTINGS) { SettingsScreen(back, go) }
            composable(Routes.PERMISSIONS) { PermissionsScreen(back) }
            composable(Routes.BACKUP) { BackupScreen(back) }
            composable(Routes.HELP) { HelpScreen(back) }
            composable(Routes.APPS) { AppsScreen(back) }
            composable(Routes.TRUST_PATTERN, arguments = listOf(navArgument("mode") { type = NavType.StringType; nullable = true; defaultValue = null })) { e ->
                com.avi.mikud.ui.screens.FamilyScreen(back, initialMode = e.arguments?.getString("mode"))
            }
        }
    }
}
