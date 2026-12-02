package com.avijeet.healthtracker.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme

val Coral = Color(0xFFFF5A78)
val Navy = Color(0xFF1C2046)
val Good = Color(0xFF4ADE80)
val Warn = Color(0xFFFBBF24)
val Bad = Color(0xFFF87171)
val Muted = Color(0xFFA0A6C8)

private val colors = Colors(
    primary = Coral,
    primaryVariant = Color(0xFFE0245E),
    secondary = Color(0xFF7DD3FC),
    secondaryVariant = Color(0xFF38BDF8),
    background = Color.Black,
    surface = Navy,
    error = Bad,
    onPrimary = Color.Black,
    onSecondary = Color.Black,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = Muted,
    onError = Color.Black,
)

@Composable
fun HealthTheme(content: @Composable () -> Unit) {
    MaterialTheme(colors = colors, content = content)
}
