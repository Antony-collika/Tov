package com.example.byokchat.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TovTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
    titleFontSize: androidx.compose.ui.unit.TextUnit = 20.sp,
) {
    TopAppBar(
        title = {
            ProvideTextStyle(
                value = TextStyle(
                    fontSize = titleFontSize,
                    fontWeight = FontWeight.SemiBold,
                ),
            ) { title() }
        },
        modifier = modifier,
        navigationIcon = navigationIcon,
        actions = actions,
        expandedHeight = 56.dp,
        colors = colors,
    )
}
