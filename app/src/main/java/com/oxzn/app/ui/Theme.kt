package com.oxzn.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.oxzn.app.Kind
import com.oxzn.app.R

object Ox {
    val Ink = Color(0xFF0A0A0B)
    val Ink2 = Color(0xFF141416)
    val Ink3 = Color(0xFF1E1E21)
    val Bone = Color(0xFFEDE9E0)
    val Dim = Color(0xFF7D7A73)
    val Faint = Color(0xFF3A3936)
    val Acid = Color(0xFFCCFF00)   // audio
    val Flare = Color(0xFFFF4A1C)  // video
    val Ice = Color(0xFF9FE7FF)    // system / engine

    fun of(kind: Kind) = if (kind == Kind.AUDIO) Acid else Flare
}

@OptIn(ExperimentalTextApi::class)
private fun uFont(w: Int) = Font(
    R.font.unbounded,
    weight = FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
)

@OptIn(ExperimentalTextApi::class)
private fun mFont(w: Int) = Font(
    R.font.jetbrains_mono,
    weight = FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
)

val Display = FontFamily(uFont(400), uFont(600), uFont(800), uFont(900))
val Mono = FontFamily(mFont(400), mFont(500), mFont(700), mFont(800))
val Serif = FontFamily(Font(R.font.instrument_serif_italic, FontWeight.Normal, FontStyle.Italic))

fun display(size: TextUnit, color: Color = Ox.Bone, w: Int = 900, track: TextUnit = (-0.04).em) =
    TextStyle(fontFamily = Display, fontWeight = FontWeight(w), fontSize = size, color = color, letterSpacing = track, lineHeight = size * 0.92f)

fun mono(size: TextUnit = 11.sp, color: Color = Ox.Bone, w: Int = 500, track: TextUnit = 0.06.em) =
    TextStyle(fontFamily = Mono, fontWeight = FontWeight(w), fontSize = size, color = color, letterSpacing = track)

fun serif(size: TextUnit, color: Color = Ox.Bone) =
    TextStyle(fontFamily = Serif, fontStyle = FontStyle.Italic, fontSize = size, color = color, letterSpacing = (-0.01).em, lineHeight = size * 1.0f)
