package com.autopilot.obd.telemetry.decoding

/**
 * Decodes the "supported PIDs" bitmaps returned by service 01 (mode 01 PID 00, 20, 40 ...).
 *
 * Bit layout per SAE J1979: the reply `41 00 <A> <B> <C> <D>` covers PIDs base+1 .. base+32 where A
 * is the most significant byte for base+1..base+8. Bit 7 of each byte is the lowest PID in that
 * group.
 */
object PidBitmapDecoder {

    /**
     * @param base the support bitmap PID itself (0x00 for PIDs 01-20, 0x20 for 21-40, ...)
     * @param data bytes after the `41 <base>` header; the first four are the bitmap.
     */
    fun decode(base: Int, data: IntArray): Set<Int> {
        if (data.size < 4) return emptySet()
        val bitmap = data.copyOfRange(0, 4)
        val supported = linkedSetOf<Int>()
        for (bitIndex in 0 until 32) {
            val byteIndex = bitIndex / 8
            val bitInByte = 7 - (bitIndex % 8)
            val isSet = (bitmap[byteIndex] shr bitInByte) and 0x01 == 1
            if (isSet) supported += base + bitIndex + 1
        }
        return supported
    }

    /** True when the bitmap advertises another support bitmap after this range. */
    fun hasNextRange(base: Int, data: IntArray): Boolean = (base + 0x20) in decode(base, data)

    /** Standard ranges to probe: 00, 20, 40, 60, 80, A0, C0, E0. */
    fun nextRangeBase(base: Int): Int? = when (base) {
        0x00 -> 0x20
        0x20 -> 0x40
        0x40 -> 0x60
        0x60 -> 0x80
        0x80 -> 0xA0
        0xA0 -> 0xC0
        0xC0 -> 0xE0
        else -> null
    }

    /** Human-readable bitmask used in tests and diagnostics. */
    fun describe(data: IntArray): String = data.take(4).joinToString(" ") { byte ->
        Integer.toBinaryString(byte and 0xFF).padStart(8, '0')
    }
}
