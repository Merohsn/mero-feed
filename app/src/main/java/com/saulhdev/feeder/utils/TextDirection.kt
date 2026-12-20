package com.saulhdev.feeder.utils

import androidx.compose.ui.unit.LayoutDirection

/**
 * Picks the layout direction for a piece of text from its first strong character, so a feed page
 * that mixes Arabic and Latin sources lays out each card in its own direction instead of forcing
 * the whole list into the device language's direction.
 */
fun textDirectionFor(text: String): LayoutDirection {
    for (char in text) {
        when (Character.getDirectionality(char)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return LayoutDirection.Ltr
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
            -> return LayoutDirection.Rtl
        }
    }
    return LayoutDirection.Ltr
}
