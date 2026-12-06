package app.calorietracker.ui

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** Formats with up to [decimals] decimals in the phone's locale (Hungarian uses a decimal comma). */
fun fmt(
    value: Double,
    decimals: Int = 0,
): String =
    NumberFormat.getNumberInstance(Locale.getDefault()).run {
        maximumFractionDigits = decimals
        minimumFractionDigits = 0
        format(value)
    }

/** Parses user input, accepting both "72.5" and "72,5". Returns null for empty or invalid text. */
fun parseNumber(text: String): Double? =
    text
        .trim()
        .replace(',', '.')
        .filterNot { it.isWhitespace() || it == '\u00A0' || it == '\u202F' }
        .replace(" ", "")
        .toDoubleOrNull()
        ?.takeIf { it.isFinite() }

/**
 * Value as text for an input field: no trailing ".0", locale decimal separator and no thousands
 * separator (an English "7,700" would read back as 7.7).
 */
fun inputText(value: Double): String =
    NumberFormat.getNumberInstance(Locale.getDefault()).run {
        isGroupingUsed = false
        maximumFractionDigits = 1
        minimumFractionDigits = 0
        format(value)
    }

fun Double.grams(): Int = roundToInt()
