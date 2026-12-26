package com.example.byokchat.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

object TovShapes {
    val extraSmall = RoundedCornerShape(4.dp)

    val small = RoundedCornerShape(8.dp)

    val medium = RoundedCornerShape(12.dp)

    val large = RoundedCornerShape(16.dp)

    val button = RoundedCornerShape(20.dp)

    val sheet = RoundedCornerShape(24.dp)

    val bubbleMine = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)

    val bubbleTheirs = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
}

val TovMaterialShapes = Shapes(
    extraSmall = TovShapes.extraSmall,
    small = TovShapes.small,
    medium = TovShapes.medium,
    large = TovShapes.large,
    extraLarge = TovShapes.sheet,
)
