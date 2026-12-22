package com.oxzn.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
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

/** One colour set for the whole app. */
data class Skin(
    val ink: Color, val ink2: Color, val ink3: Color,
    val bone: Color, val dim: Color, val faint: Color,
    val acid: Color, val flare: Color, val ice: Color,
) {
    fun lerp(o: Skin, t: Float) = Skin(
        androidx.compose.ui.graphics.lerp(ink, o.ink, t), androidx.compose.ui.graphics.lerp(ink2, o.ink2, t), androidx.compose.ui.graphics.lerp(ink3, o.ink3, t),
        androidx.compose.ui.graphics.lerp(bone, o.bone, t), androidx.compose.ui.graphics.lerp(dim, o.dim, t), androidx.compose.ui.graphics.lerp(faint, o.faint, t),
        androidx.compose.ui.graphics.lerp(acid, o.acid, t), androidx.compose.ui.graphics.lerp(flare, o.flare, t), androidx.compose.ui.graphics.lerp(ice, o.ice, t),
    )

    /** swap light and dark, keep the loud colours loud */
    fun inverted() = Skin(bone, bone.copy(alpha = 1f).darkenTo(0.88f), bone.darkenTo(0.78f), ink, faint, dim, flare, acid, ice.darkenTo(0.55f))
}

private fun Color.darkenTo(k: Float) = Color(red * k, green * k, blue * k, alpha)

/** The theme engine. Every screen reads [Ox], and [Ox] reads the current skin. */
object Themes {
    val names = listOf("ACID", "THERMAL", "ULTRAVIOLET", "MONO", "SAFETY", "VAPOR", "BLOOD", "COVER")

    fun base(name: String): Skin = when (name) {
        "THERMAL" -> Skin(Color(0xFF0B0612), Color(0xFF170C1E), Color(0xFF24132C), Color(0xFFFFE9D6), Color(0xFF9A7F86), Color(0xFF3F2B3A), Color(0xFFFFB000), Color(0xFFFF2E63), Color(0xFF7B2FFF))
        "ULTRAVIOLET" -> Skin(Color(0xFF07021A), Color(0xFF110830), Color(0xFF1C0F45), Color(0xFFEDE6FF), Color(0xFF8A7FB8), Color(0xFF2E2560), Color(0xFFB026FF), Color(0xFF00F0FF), Color(0xFFFF4FD8))
        "MONO" -> Skin(Color(0xFF000000), Color(0xFF0E0E0E), Color(0xFF1A1A1A), Color(0xFFFFFFFF), Color(0xFF8C8C8C), Color(0xFF333333), Color(0xFFFFFFFF), Color(0xFFBDBDBD), Color(0xFFE0E0E0))
        "SAFETY" -> Skin(Color(0xFF111111), Color(0xFF1B1B1B), Color(0xFF262626), Color(0xFFF4F1EA), Color(0xFF8A877F), Color(0xFF3A3936), Color(0xFFFF6A00), Color(0xFFFFE600), Color(0xFF00A3FF))
        "VAPOR" -> Skin(Color(0xFF14082A), Color(0xFF1E0E3B), Color(0xFF2A1650), Color(0xFFFFF0FB), Color(0xFFB39BC8), Color(0xFF4A3470), Color(0xFFFF71CE), Color(0xFF01CDFE), Color(0xFF05FFA1))
        "BLOOD" -> Skin(Color(0xFF0A0000), Color(0xFF160203), Color(0xFF220406), Color(0xFFF7E8E4), Color(0xFF8E6E6A), Color(0xFF3D1A1A), Color(0xFFFF1A1A), Color(0xFFFFFFFF), Color(0xFFFF8A8A))
        else -> Skin(Color(0xFF0A0A0B), Color(0xFF141416), Color(0xFF1E1E21), Color(0xFFEDE9E0), Color(0xFF7D7A73), Color(0xFF3A3936), Color(0xFFCCFF00), Color(0xFFFF4A1C), Color(0xFF9FE7FF))
    }

    /** COVER: build a skin from the now-playing cover's three colours */
    fun fromCover(pal: List<Int>?): Skin {
        if (pal == null || pal.size < 3) return base("ACID")
        val v = Color(pal[0]); val d = Color(pal[1]); val l = Color(pal[2])
        val ink = d.darkenTo(0.18f).copy(alpha = 1f)
        return Skin(ink, d.darkenTo(0.26f), d.darkenTo(0.36f), Color(0xFFF2EEE6), l.darkenTo(0.6f), d.darkenTo(0.5f), v.boost(), l.boost(), Color(0xFFFFFFFF))
    }

    private fun Color.boost(): Color {
        val mx = maxOf(red, green, blue).coerceAtLeast(0.01f)
        return Color((red / mx).coerceIn(0f, 1f), (green / mx).coerceIn(0f, 1f), (blue / mx).coerceIn(0f, 1f))
    }

    fun target(name: String, invert: Boolean, coverPal: List<Int>?): Skin {
        val b = if (name == "COVER") fromCover(coverPal) else base(name)
        return if (invert) b.inverted() else b
    }

    var skin by mutableStateOf(base("ACID"))
}

object Ox {
    val Ink get() = Themes.skin.ink
    val Ink2 get() = Themes.skin.ink2
    val Ink3 get() = Themes.skin.ink3
    val Bone get() = Themes.skin.bone
    val Dim get() = Themes.skin.dim
    val Faint get() = Themes.skin.faint
    val Acid get() = Themes.skin.acid   // audio
    val Flare get() = Themes.skin.flare  // video
    val Ice get() = Themes.skin.ice    // system / engine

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
