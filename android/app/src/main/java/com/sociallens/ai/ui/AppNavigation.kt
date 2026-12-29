package com.sociallens.ai.ui

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.sociallens.ai.R
import com.sociallens.ai.Shared
import com.sociallens.ai.ui.favorites.FavoritesScreen
import com.sociallens.ai.ui.favorites.FavoritesViewModel
import com.sociallens.ai.ui.history.HistoryScreen
import com.sociallens.ai.ui.history.HistoryViewModel
import com.sociallens.ai.ui.home.HomeScreen
import com.sociallens.ai.ui.home.HomeViewModel
import com.sociallens.ai.ui.library.AddScreen
import com.sociallens.ai.ui.library.AddViewModel
import com.sociallens.ai.ui.library.LibraryScreen
import com.sociallens.ai.ui.library.LibraryViewModel
import com.sociallens.ai.ui.results.ResultsScreen
import com.sociallens.ai.ui.results.ResultsViewModel
import com.sociallens.ai.ui.settings.SettingsScreen
import com.sociallens.ai.ui.settings.SettingsViewModel

private enum class Tab(val route: String, val icon: Int, val label: Int) {
    HOME("home", R.drawable.ic_home, R.string.tab_home),
    COLLECTION("collection", R.drawable.ic_collection, R.string.tab_collection),
    HISTORY("history", R.drawable.ic_history, R.string.tab_history),
    FAVORITES("favorites", R.drawable.ic_favorite_border, R.string.tab_favorites),
}

private fun NavHostController.openTab(tab: Tab) = navigate(tab.route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun AppNavigation(shared: Shared?, onSharedUsed: () -> Unit) {
    val navigation = rememberNavController()
    val route = navigation.currentBackStackEntryAsState().value?.destination?.route

    LaunchedEffect(shared) {
        when (shared) {
            // The home screen takes the image itself once it is visible.
            is Shared.Image -> navigation.popBackStack(Tab.HOME.route, inclusive = false)
            is Shared.Post -> {
                navigation.navigate("add?link=${Uri.encode(shared.link)}")
                onSharedUsed()
            }
            null -> Unit
        }
    }

    Scaffold(
        bottomBar = {
            if (Tab.entries.any { it.route == route }) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = tab.route == route,
                            onClick = { navigation.openTab(tab) },
                            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                            label = {
                                Text(
                                    stringResource(tab.label),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }
        },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            Screens(navigation, (shared as? Shared.Image)?.uri, onSharedUsed)
        }
    }
}

@Composable
private fun Screens(
    navigation: NavHostController,
    sharedImage: Uri?,
    onSharedImageUsed: () -> Unit,
) {
    fun openResults(searchId: String) = navigation.navigate("results/$searchId")

    NavHost(navigation, startDestination = Tab.HOME.route) {
        composable(Tab.HOME.route) {
            HomeScreen(
                viewModel = appViewModel { HomeViewModel(it) },
                sharedImage = sharedImage,
                onSharedImageUsed = onSharedImageUsed,
                onOpenResults = ::openResults,
                onOpenHistory = { navigation.openTab(Tab.HISTORY) },
                onOpenSettings = { navigation.navigate("settings") },
            )
        }
        composable(Tab.COLLECTION.route) {
            LibraryScreen(
                viewModel = appViewModel { LibraryViewModel(it) },
                onAdd = { navigation.navigate("add") },
            )
        }
        composable(Tab.HISTORY.route) {
            HistoryScreen(appViewModel { HistoryViewModel(it) }, ::openResults)
        }
        composable(Tab.FAVORITES.route) {
            FavoritesScreen(appViewModel { FavoritesViewModel(it) })
        }
        composable("results/{searchId}") { entry ->
            val searchId = entry.arguments?.getString("searchId").orEmpty()
            ResultsScreen(
                viewModel = appViewModel { ResultsViewModel(it, searchId) },
                onBack = { navigation.popBackStack() },
            )
        }
        composable("add?link={link}") { entry ->
            val link = entry.arguments?.getString("link").orEmpty()
            AddScreen(
                viewModel = appViewModel { AddViewModel(it, link) },
                onDone = {
                    navigation.popBackStack()
                    navigation.openTab(Tab.COLLECTION)
                },
                onBack = { navigation.popBackStack() },
            )
        }
        composable("settings") {
            SettingsScreen(
                viewModel = appViewModel { SettingsViewModel(it) },
                onBack = { navigation.popBackStack() },
            )
        }
    }
}
