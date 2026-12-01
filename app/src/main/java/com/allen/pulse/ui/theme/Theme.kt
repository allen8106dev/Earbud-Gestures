package com.allen.pulse.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable fun PulseTheme(darkTheme: Boolean=isSystemInDarkTheme(),accent: String="Violet",content: @Composable ()->Unit) {
    val colors=if(darkTheme) darkColorScheme(primary=Color(0xFFB4A0FF),onPrimary=Color(0xFF24184E),
        background=Color(0xFF101014),surface=Color(0xFF101014),surfaceContainer=Color(0xFF1A1A20),
        surfaceVariant=Color(0xFF24232C),onSurface=Color(0xFFF0EDF5),onSurfaceVariant=Color(0xFFA7A3B3),outlineVariant=Color(0xFF33313C))
    else lightColorScheme(primary=Color(0xFF6544C3),background=Color(0xFFF9F7F2),surface=Color(0xFFF9F7F2),
        surfaceContainer=Color(0xFFF0EDE7),surfaceVariant=Color(0xFFEAE5F2),onSurface=Color(0xFF201D28),onSurfaceVariant=Color(0xFF6D6579))
    val selected=if(accent=="Blue") colors.copy(primary=if(darkTheme) Color(0xFF9BBEFF) else Color(0xFF315FBC)) else colors
    MaterialTheme(colorScheme=selected,typography=Typography,content=content)
}
