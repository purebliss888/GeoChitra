package com.geochitra.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.geochitra.camera.CameraScreen
import com.geochitra.settings.SettingsScreen

private const val SLIDE_MS = 250
private const val FADE_MS = 150

@Composable
fun AppNavigation(hasPermission: Boolean) {

    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = AppDestination.Camera.route,
        enterTransition = { slideInHorizontally(tween(SLIDE_MS)) { fullWidth -> fullWidth } },
        exitTransition = { fadeOut(tween(FADE_MS)) },
        popEnterTransition = { fadeIn(tween(FADE_MS)) },
        popExitTransition = { slideOutHorizontally(tween(SLIDE_MS)) { fullWidth -> fullWidth } }
    ) {

        composable(AppDestination.Camera.route) {
            CameraScreen(
                hasPermission = hasPermission,
                onOpenSettings = { navController.navigate(AppDestination.Settings.route) }
            )
        }

        composable(AppDestination.Settings.route) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}
