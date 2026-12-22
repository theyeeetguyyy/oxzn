package com.oxzn.app.fx

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Everything that bends the sound, in one place. The UI writes here, the audio
 * thread and the player service read from here. All of it works offline.
 */
object Fx {
    /** gain per band in dB, same six bands the visualiser splits into: sub, bass, low-mid, mid, high-mid, air */
    val eq = FloatArray(6)
    @Volatile var eqVersion = 0
    @Volatile var eqOn = true

    /** 0..1 amounts */
    @Volatile var wide = 0f
    @Volatile var orbit = 0f     // "8D": the sound circles your head
    @Volatile var crush = 0f     // bit and sample-rate crush
    @Volatile var space = 0f     // a small room / hall
    @Volatile var radio = 0f     // the tuner: 0 clear, 1 all static and a tinny AM band
    @Volatile var master = 1f    // used by the sleep timer fade

    /** phone buzzes on every kick */
    @Volatile var feel = false
    /** camera light flashes on every kick (party mode) */
    @Volatile var torch = false
    /** seconds to fade out the end of a song and fade the next one in (0 = off) */
    @Volatile var fade = 0
    /** gain from the song-to-song fade, multiplied with the sleep timer's */
    @Volatile var fadeGain = 1f

    val speed = MutableStateFlow(1f)
    val pitch = MutableStateFlow(1f)

    /** tape-stop brake: set true and the player winds down like a turntable losing power */
    val brake = MutableStateFlow(0)
    /** A-B loop in ms, -1 = unset */
    val loopA = MutableStateFlow(-1L)
    val loopB = MutableStateFlow(-1L)
    /** wall-clock ms at which the sleep timer ends playback, 0 = off */
    val sleepAt = MutableStateFlow(0L)
    val sleepTotal = MutableStateFlow(0L)

    val presets = linkedMapOf(
        "FLAT" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f),
        "SUBQUAKE" to floatArrayOf(9f, 5f, -1f, -2f, 0f, 1f),
        "AIRHEAD" to floatArrayOf(-2f, -1f, -1f, 1f, 4f, 8f),
        "SMILE" to floatArrayOf(6f, 3f, -2f, -3f, 3f, 6f),
        "PHONE" to floatArrayOf(-12f, -10f, 2f, 8f, 2f, -12f),
        "UNDERWATER" to floatArrayOf(4f, 3f, 0f, -6f, -12f, -12f),
        "VOCAL" to floatArrayOf(-3f, -2f, 1f, 4f, 3f, 0f),
    )

    fun setBand(i: Int, db: Float) { eq[i] = db.coerceIn(-12f, 12f); eqVersion++ }
    fun setAll(g: FloatArray) { for (i in 0 until 6) eq[i] = g[i]; eqVersion++ }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("fx", 0).edit().apply {
            for (i in 0 until 6) putFloat("eq$i", eq[i])
            putBoolean("eqOn", eqOn)
            putFloat("wide", wide); putFloat("orbit", orbit); putFloat("crush", crush); putFloat("space", space)
            putFloat("speed", speed.value); putFloat("pitch", pitch.value)
            putBoolean("feel", feel); putInt("fade", fade)
        }.apply()
    }

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences("fx", 0)
        for (i in 0 until 6) eq[i] = p.getFloat("eq$i", 0f)
        eqOn = p.getBoolean("eqOn", true)
        wide = p.getFloat("wide", 0f); orbit = p.getFloat("orbit", 0f); crush = p.getFloat("crush", 0f); space = p.getFloat("space", 0f)
        speed.value = p.getFloat("speed", 1f); pitch.value = p.getFloat("pitch", 1f)
        feel = p.getBoolean("feel", false); fade = p.getInt("fade", 0)
        eqVersion++
    }

    fun reset() {
        setAll(FloatArray(6)); wide = 0f; orbit = 0f; crush = 0f; space = 0f
        speed.value = 1f; pitch.value = 1f
    }
}
