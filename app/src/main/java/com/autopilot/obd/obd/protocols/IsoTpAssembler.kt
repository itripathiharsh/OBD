package com.autopilot.obd.obd.protocols

/**
 * Reassembles ISO-TP (ISO 15765-2) multi-frame responses.
 *
 * When ELM327 has automatic formatting enabled (ATCAF1, the default) it usually concatenates frames
 * for us. Clones frequently ignore CAF, and Service 09 (VIN) always needs several frames, so we
 * handle both raw and formatted input:
 *
 *  - Single frame: `<len> <data...>` (PCI type 0)
 *  - First frame:  `1<len_hi> <len_lo> <6 data bytes>` (PCI type 1, length 12 bit)
 *  - Consecutive:  `2<seq> <7 data bytes>` (PCI type 2)
 *
 * Frame payloads that already start with `41`/`42`... service bytes are treated as data and passed
 * through untouched, which keeps non-CAN protocols working.
 */
object IsoTpAssembler {

    data class Frame(val bytes: IntArray, val raw: String, val header: String? = null)

    fun assemble(frames: List<Frame>): IntArray {
        if (frames.isEmpty()) return IntArray(0)

        // Frames arriving with a header carry the payload only (the parser strips the header), but
        // they still include the ISO-TP PCI byte, so they are normalised like any other payload.
        if (frames.size == 1) return normaliseSingle(frames.first().bytes)

        val joined = mutableListOf<Int>()
        for (frame in frames) {
            val payload = frame.bytes
            if (payload.isEmpty()) continue
            val pci = payload[0]
            val type = (pci shr 4) and 0x0F
            when (type) {
                0 -> {
                    val length = pci and 0x0F
                    if (length == 0 || payload.size < 1 + length) {
                        joined += payload.drop(1)
                    } else {
                        joined += payload.copyOfRange(1, 1 + length).toList()
                    }
                }
                1 -> {
                    val length = ((pci and 0x0F) shl 8) or (payload.getOrElse(1) { 0 })
                    val data = payload.drop(2)
                    joined += if (length in 1..data.size) data.take(length) else data
                }
                2 -> joined += payload.drop(1)
                else -> joined += payload.toList()
            }
        }
        return joined.toIntArray()
    }

    /**
     * Handles the "one big formatted payload" case. ELM327 formatted multi-frame responses start
     * with the byte count for the *first* frame only (e.g. `10 14` for a 20-byte VIN message), so
     * we strip that 2-byte PCI header when present.
     */
    private fun normaliseSingle(bytes: IntArray): IntArray {
        if (bytes.size < 3) return bytes
        val pci = bytes[0]
        val type = (pci shr 4) and 0x0F
        if (type == 1) {
            val declared = ((pci and 0x0F) shl 8) or bytes[1]
            val data = bytes.copyOfRange(2, bytes.size)
            return if (declared in 1..data.size) data.copyOf(declared) else data
        }
        if (type == 0) {
            val declared = pci and 0x0F
            if (declared in 1..(bytes.size - 1)) return bytes.copyOfRange(1, 1 + declared)
        }
        return bytes
    }

    /**
     * Picks the ECU frame we care about. With headers on, replies from multiple ECUs appear and we
     * prefer the engine ECU (0x7E8 for CAN), otherwise the first responding module.
     */
    fun selectEngineFrames(frames: List<Frame>): List<Frame> {
        if (frames.isEmpty()) return frames
        val ranked = frames.sortedBy { f ->
            when (f.header?.take(3)?.toIntOrNull(16)) {
                0x7E8 -> 0
                0x7E0 -> 1
                null -> 2
                else -> 3
            }
        }
        val best = ranked.firstOrNull() ?: return frames
        if (best.header == null) return frames
        return frames.filter { it.header == best.header }
    }
}
