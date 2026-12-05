package com.example.byokchat.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Tov shape tokens (30/11/2026).
 *
 * Every corner radius in the app, in one place. Values are the current
 * ones — tokenising changes nothing on screen; it only gives each radius
 * a name, so a later decision (e.g. unifying a radius) is one edit.
 * Cards stay 16dp.
 *
 * The 24dp spots (chat input bar, ContextRing popup) keep 24dp — Duy has
 * not decided to change them. Chat bubbles keep their asymmetric
 * 18dp/4dp shape. The 20dp radius is used for pills and chips (Invite /
 * Stop buttons, drawer chips, badges, popup menu) — it keeps its value
 * here even though Invite/Stop no longer use a pill container.
 */
object TovShapes {
    /** Smallest radius: progress bars, tiny indicators. */
    val extraSmall = RoundedCornerShape(4.dp)

    /** Small radius: popup menus, chips. */
    val small = RoundedCornerShape(8.dp)

    /** Medium radius: code blocks, image thumbnails, badges. */
    val medium = RoundedCornerShape(12.dp)

    /** Large radius: cards (Settings, Session, Token budget). */
    val large = RoundedCornerShape(16.dp)

    /** Pill radius: Invite/Stop buttons, drawer chips, badges, popup menu. */
    val button = RoundedCornerShape(20.dp)

    /** Largest radius: chat input bar, ContextRing popup. */
    val sheet = RoundedCornerShape(24.dp)

    /** Chat bubble of my own messages: square corner at the bottom right. */
    val bubbleMine = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)

    /** Chat bubble of other members' messages: square corner at the bottom left. */
    val bubbleTheirs = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)
}

/**
 * The M3 shape slots, mapped onto Tov's radii. extraLarge is 24dp in Tov
 * (the largest radius in use); the M3 default is 28dp, which nothing in
 * the app uses.
 */
val TovMaterialShapes = Shapes(
    extraSmall = TovShapes.extraSmall,
    small = TovShapes.small,
    medium = TovShapes.medium,
    large = TovShapes.large,
    extraLarge = TovShapes.sheet,
)
