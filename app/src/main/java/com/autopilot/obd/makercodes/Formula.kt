package com.autopilot.obd.makercodes

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Turns the bytes of an answer into a number, in the notation most OBD apps share: A is the first data byte,
 * B the second and so on (AA follows Z). Supports + - * / ^ & | ( ), {A:3} for one bit, and SIGNED, INT16, INT24,
 * INT32, ABS, MIN, MAX. Anything else is refused when the code is saved, never guessed.
 */
class Formula private constructor(private val root: (IntArray) -> Double?) {

    /** Null when the answer is too short for this formula or the result is not a number. */
    fun evaluate(data: IntArray): Double? = root(data)?.takeIf { it.isFinite() }

    private class Bad(message: String) : Exception(message)

    private class Parser(text: String) {
        private val s = text.uppercase().filterNot { it.isWhitespace() }
        private val split = Regex("[A-Za-z0-9.]\\s+[A-Za-z0-9.]").containsMatchIn(text)
        private var i = 0

        fun parse(): (IntArray) -> Double? {
            if (s.isEmpty()) throw Bad("The formula is empty.")
            if (split) throw Bad("A sign like + or * is missing between two parts.")
            val e = or()
            if (i < s.length) throw Bad("\"${s.substring(i)}\" is not understood.")
            return e
        }

        private fun eat(c: Char): Boolean = (i < s.length && s[i] == c).also { if (it) i++ }
        private fun need(c: Char) { if (!eat(c)) throw Bad("\"$c\" is missing.") }

        private fun join(a: (IntArray) -> Double?, b: (IntArray) -> Double?, f: (Double, Double) -> Double): (IntArray) -> Double? =
            { d -> a(d)?.let { x -> b(d)?.let { y -> f(x, y) } } }

        private fun or(): (IntArray) -> Double? { var a = and(); while (eat('|')) { val b = and(); a = join(a, b) { x, y -> (x.toLong() or y.toLong()).toDouble() } }; return a }
        private fun and(): (IntArray) -> Double? { var a = sum(); while (eat('&')) { val b = sum(); a = join(a, b) { x, y -> (x.toLong() and y.toLong()).toDouble() } }; return a }

        private fun sum(): (IntArray) -> Double? {
            var a = product()
            while (true) {
                a = if (eat('+')) join(a, product()) { x, y -> x + y } else if (eat('-')) join(a, product()) { x, y -> x - y } else return a
            }
        }

        private fun product(): (IntArray) -> Double? {
            var a = sign()
            while (true) {
                a = if (eat('*')) join(a, sign()) { x, y -> x * y } else if (eat('/')) join(a, sign()) { x, y -> x / y } else return a
            }
        }

        private fun sign(): (IntArray) -> Double? {
            if (eat('-')) { val e = sign(); return { d -> e(d)?.let { -it } } }
            if (eat('+')) return sign()
            val a = atom()
            return if (eat('^')) join(a, sign()) { x, y -> x.pow(y) } else a
        }

        private fun atom(): (IntArray) -> Double? {
            if (eat('(')) return or().also { need(')') }
            if (eat('{')) {
                val b = byte(word())
                need(':')
                val bit = number().toInt()
                if (bit !in 0..7) throw Bad("A bit number goes from 0 to 7.")
                need('}')
                return { d -> d.getOrNull(b)?.let { ((it shr bit) and 1).toDouble() } }
            }
            if (i < s.length && (s[i].isDigit() || s[i] == '.')) { val n = number(); return { n } }
            val w = word()
            if (!eat('(')) { val b = byte(w); return { d -> d.getOrNull(b)?.toDouble() } }
            val args = mutableListOf(or())
            while (eat(',') || eat(':')) args += or()
            need(')')
            fun count(n: Int) { if (args.size != n) throw Bad("$w needs $n value${if (n == 1) "" else "s"}.") }
            fun whole(n: Int): (IntArray) -> Double? { count(n); return { d -> args.map { it(d) }.let { v -> if (null in v) null else v.fold(0.0) { a, b -> a * 256 + b!! } } } }
            return when (w) {
                "SIGNED" -> { count(1); { d -> args[0](d)?.let { if (it < 128) it else if (it < 256) it - 256 else if (it < 32_768) it else it - 65_536 } } }
                "ABS" -> { count(1); { d -> args[0](d)?.let { abs(it) } } }
                "MIN" -> { count(2); join(args[0], args[1]) { x, y -> min(x, y) } }
                "MAX" -> { count(2); join(args[0], args[1]) { x, y -> max(x, y) } }
                "INT16" -> whole(2)
                "INT24" -> whole(3)
                "INT32" -> whole(4)
                else -> throw Bad("$w is not supported.")
            }
        }

        private fun number(): Double {
            val from = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(from, i).toDoubleOrNull() ?: throw Bad("A number is missing.")
        }

        private fun word(): String {
            val from = i
            while (i < s.length && (s[i] in 'A'..'Z' || (i > from && s[i].isDigit()))) i++
            if (from == i) throw Bad(if (i < s.length) "\"${s[i]}\" is not understood." else "The formula is not complete.")
            return s.substring(from, i)
        }

        private fun byte(w: String): Int = when {
            w.length == 1 && w[0] in 'A'..'Z' -> w[0] - 'A'
            w.length == 2 && w.all { it in 'A'..'Z' } -> (w[0] - 'A' + 1) * 26 + (w[1] - 'A')
            else -> throw Bad("$w is not supported.")
        }
    }

    companion object {
        fun parse(text: String): Result<Formula> = runCatching { Formula(Parser(text).parse()) }
    }
}
