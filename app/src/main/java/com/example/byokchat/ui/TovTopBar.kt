package com.example.byokchat.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.ProvideTextStyle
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

/**
 * Thanh trên dùng chung toàn app (Duy 06/12/2026): cao 56dp, title
 * 20sp SemiBold như title màn Members. TopAppBar mặc định của
 * Material 3 cao 64dp, title 22sp (titleLarge).
 *
 * Title được bọc bằng ProvideTextStyle nên các title Text(...) không
 * style sẵn trong từng màn tự nhận 20sp SemiBold; title nào đặt
 * fontSize explicit (vd màn Members) thì giữ giá trị của nó. Màu chữ
 * vẫn lấy từ LocalContentColor (titleContentColor của colors) như cũ.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TovTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
) {
    TopAppBar(
        title = {
            ProvideTextStyle(
                value = TextStyle(
                    fontSize = 20.sp,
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
