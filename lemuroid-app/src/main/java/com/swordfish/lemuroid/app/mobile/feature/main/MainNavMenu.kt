package com.swordfish.lemuroid.app.mobile.feature.main

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.app.shared.icons.PlayRetroIcons

fun NavHostController.navigateToMainTab(route: MainRoute) {
    navigate(route.route) {
        popUpTo(graph.findStartDestination().id) {
            saveState = false
        }
        launchSingleTop = true
        restoreState = false
    }
}

@Composable
fun MainNavMenu(navController: NavHostController) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                PlayRetroIcons.Settings,
                stringResource(R.string.title_settings),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MainNavigationRoutes.values().forEach { destination ->
                DropdownMenuItem(
                    text = { Text(stringResource(destination.titleId)) },
                    onClick = {
                        open = false
                        navController.navigateToMainTab(destination.route)
                    },
                    leadingIcon = {
                        Icon(destination.unselectedIcon, contentDescription = null)
                    },
                )
            }
        }
    }
}
