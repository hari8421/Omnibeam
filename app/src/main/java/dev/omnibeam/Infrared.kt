package dev.omnibeam

data class Wave(val hz: Int, val pulses: IntArray)
object Infrared {
    private fun bits(value: Long, count: Int) = List(count) { ((value ushr it) and 1).toInt() }
    private fun distance(hz: Int, header: List<Int>, mark: Int, zero: Int, one: Int, data: List<Int>) =
        Wave(hz, (header + data.flatMap { listOf(mark, if (it == 1) one else zero) } + mark).toIntArray())

    fun wave(s: Signal, toggle: Boolean): Wave {
        val a = s.address
        val c = s.command
        return when (s.protocol) {
            "raw" -> Wave(s.hz, s.raw.split(' ').map(String::toInt).toIntArray())
            "NEC", "NECext", "Samsung32" -> {
                val bytes = when (s.protocol) {
                    "NECext" -> listOf(a, a shr 8, c, c shr 8)
                    "Samsung32" -> listOf(a, a, c, c.inv())
                    else -> listOf(a, a.inv(), c, c.inv())
                }
                distance(38000, listOf(if (s.protocol == "Samsung32") 4500 else 9000, 4500),
                    560, 560, 1690, bytes.flatMap { bits(it, 8) })
            }
            "SIRC", "SIRC15", "SIRC20" -> {
                val data = bits(c, 7) + bits(a, when (s.protocol) { "SIRC15" -> 8; "SIRC20" -> 13; else -> 5 })
                val frame = (listOf(2400, 600) + data.flatMap { listOf(if (it == 1) 1200 else 600, 600) }).dropLast(1)
                val period = frame + (45000 - frame.sum())
                Wave(40000, (period + period + frame).toIntArray())
            }
            "RC5", "RC5X" -> {
                val data = listOf(1, if (s.protocol == "RC5X") 0 else 1, if (toggle) 1 else 0) +
                    bits(a, 5).reversed() + bits(c, 6).reversed()
                val halves = data.flatMap { listOf(it == 0, it == 1) }.dropWhile { !it }
                val pulses = mutableListOf<Int>()
                var last = false
                for (half in halves) {
                    if (half == last) pulses[pulses.lastIndex] += 889 else pulses.add(889)
                    last = half
                }
                Wave(36000, pulses.toIntArray())
            }
            "Kaseikyo" -> {
                val vendor = (a shr 8) and 0xffff
                val parity = vendor xor (vendor shr 4) xor (vendor shr 8) xor (vendor shr 12)
                val b2 = (a and 0xf0) or (parity and 15)
                val b3 = (a and 15) or ((c and 15) shl 4)
                val b4 = (((a shr 24) and 3) shl 6) or (c shr 4)
                distance(38000, listOf(3456, 1728), 432, 432, 1296,
                    listOf(vendor, vendor shr 8, b2, b3, b4, b2 xor b3 xor b4).flatMap { bits(it, 8) })
            }
            else -> error("Unknown IR protocol")
        }
    }

    val modes = listOf("Cool", "Heat", "Dry", "Auto", "Fan")
    val fans = listOf("Auto", "Low", "Medium", "High", "Max")
    fun acBytes(d: Device): IntArray {
        val bytes = IntArray(18)
        listOf(0x23, 0xcb, 0x26, 1, 0).forEachIndexed { i, v -> bytes[i] = v }
        bytes[5] = if (d.power) 32 else 0
        bytes[6] = listOf(3, 1, 2, 4, 7)[d.mode] shl 3
        bytes[7] = d.temp - 16
        bytes[8] = listOf(0x36, 0x30, 0x32, 0x30, 0x37)[d.mode]
        bytes[9] = 0x40 or (if (d.fan == 0) 0x80 else d.fan) or (if (d.swing) 0x38 else 0)
        bytes[17] = bytes.sum() and 255
        return bytes
    }
    fun climate(d: Device): Wave {
        val frame = distance(38000, listOf(3400, 1750), 450, 420, 1300,
            acBytes(d).flatMap { bits(it.toLong(), 8) }).pulses
        frame[frame.lastIndex] = 440
        return Wave(38000, frame + 15500 + frame)
    }
}
