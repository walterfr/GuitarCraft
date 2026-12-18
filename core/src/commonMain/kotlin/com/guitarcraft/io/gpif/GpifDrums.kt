package com.guitarcraft.io.gpif

/** GPIF names a drum sound by an element and a variation, the model by its MIDI key in [com.guitarcraft.model.Note.fret]. */
internal object GpifDrums {
    data class Sound(val element: Int, val variation: Int)

    private val KEYS = mapOf(
        Sound(0, 0) to 36, Sound(1, 0) to 38, Sound(2, 0) to 99, Sound(3, 0) to 56, Sound(4, 0) to 102,
        Sound(5, 0) to 43, Sound(6, 0) to 45, Sound(7, 0) to 47, Sound(8, 0) to 48, Sound(9, 0) to 50,
        Sound(10, 0) to 42, Sound(11, 0) to 44, Sound(12, 0) to 57, Sound(13, 0) to 49, Sound(14, 0) to 55,
        Sound(15, 0) to 51, Sound(1, 1) to 91, Sound(10, 1) to 92, Sound(10, 2) to 46, Sound(15, 1) to 93,
    )
    private val SOUNDS = KEYS.entries.associate { (sound, key) -> key to sound }

    private const val SNARE = 38

    /** Keys without a sound of their own: the nearest one that has. Any other key is written as a snare. */
    private val NEAREST = mapOf(
        35 to 36, // acoustic bass drum: bass drum
        41 to 43, // low floor tom: lowest tom
        52 to 57, // china: medium crash
        53 to 51, // ride bell: ride
        54 to 42, // tambourine: closed hi-hat
        59 to 51, // ride 2: ride
    )

    fun hasSound(key: Int): Boolean = key in SOUNDS

    fun soundOf(key: Int): Sound = SOUNDS[key] ?: SOUNDS.getValue(NEAREST[key] ?: SNARE)

    /** An unknown variation sounds like the plain element, an unknown element like a snare. */
    fun keyOf(element: Int, variation: Int): Int = KEYS[Sound(element, variation)] ?: KEYS[Sound(element, 0)] ?: SNARE
}
