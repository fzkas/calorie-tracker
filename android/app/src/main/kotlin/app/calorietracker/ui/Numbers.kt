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
        .replace(" ", "")
        .toDoubleOrNull()
        ?.takeIf { it.isFinite() }

/** Value as text for an input field: no trailing ".0", locale decimal separator. */
fun inputText(value: Double): String = fmt(value, 1).replace(" ", "")

fun Double.grams(): Int = roundToInt()
