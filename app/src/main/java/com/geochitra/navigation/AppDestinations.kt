package com.geochitra.navigation


sealed class AppDestination(val route: String) {
    data object Camera : AppDestination("camera")
    data object Settings : AppDestination("settings")
}