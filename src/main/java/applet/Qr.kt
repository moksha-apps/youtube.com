package applet

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// A QR code of one fixed size, version 3 with medium correction. That holds 42 characters, and a link to a video with
// its second has at most 36.
private const val SIDE = 29
private const val DATA = 44
private const val CHECKS = 26
const val QR_ROOM = 42

private val powers = IntArray(255).also { var x = 1; for (i in it.indices) { it[i] = x; x = x shl 1; if (x > 255) x = x xor 0x11d } }
private val logs = IntArray(256).also { for (i in powers.indices) it[powers[i]] = i }
private fun times(a: Int, b: Int) = if (a == 0 || b == 0) 0 else powers[(logs[a] + logs[b]) % 255]

/** The Reed-Solomon bytes that repair a code which is partly covered. */
private fun checks(data: IntArray): IntArray {
    var factors = intArrayOf(1)
    for (i in 0 until CHECKS) factors = IntArray(factors.size + 1) { at -> factors.getOrElse(at) { 0 } xor times(factors.getOrElse(at - 1) { 0 }, powers[i]) }
    val left = data + IntArray(CHECKS)
    for (i in data.indices) { val lead = left[i]; if (lead != 0) for (j in factors.indices) left[i + j] = left[i + j] xor times(factors[j], lead) }
    return left.copyOfRange(data.size, left.size)
}

private fun bytesOf(text: String): IntArray {
    val bits = StringBuilder()
    fun put(value: Int, count: Int) { for (i in count - 1 downTo 0) bits.append(if (value shr i and 1 == 1) '1' else '0') }
    put(4, 4)
    put(text.length, 8)
    for (letter in text) put(letter.code, 8)
    put(0, minOf(4, DATA * 8 - bits.length))
    while (bits.length % 8 != 0) bits.append('0')
    val filled = bits.chunked(8).map { it.toInt(2) }
    return IntArray(DATA) { filled.getOrElse(it) { at -> if ((at - filled.size) % 2 == 0) 0xEC else 0x11 } }
}

/** The dark squares of the code, by row and column, or null for a text that does not fit. */
internal fun qr(text: String): Array<BooleanArray>? {
    if (text.isEmpty() || text.length > QR_ROOM || text.any { it.code !in 32..126 }) return null
    val dark = Array(SIDE) { BooleanArray(SIDE) }
    val fixed = Array(SIDE) { BooleanArray(SIDE) }
    fun set(row: Int, column: Int, on: Boolean) { if (row in 0 until SIDE && column in 0 until SIDE) { dark[row][column] = on; fixed[row][column] = true } }
    for (i in 0 until SIDE) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
    // Three large corners with a light border, and the small one that shows how the picture is tilted.
    for ((top, start) in listOf(0 to 0, 0 to SIDE - 7, SIDE - 7 to 0)) for (y in -1..7) for (x in -1..7)
        set(top + y, start + x, y in 0..6 && x in 0..6 && (y == 0 || y == 6 || x == 0 || x == 6 || y in 2..4 && x in 2..4))
    for (y in -2..2) for (x in -2..2) set(22 + y, 22 + x, maxOf(kotlin.math.abs(y), kotlin.math.abs(x)) != 1)
    // The correction and the mask used here, twice.
    val format = "101010000010010"
    for ((i, bit) in format.withIndex()) {
        val on = bit == '1'
        when { i < 6 -> set(8, i, on); i == 6 -> set(8, 7, on); i == 7 -> set(8, 8, on); i == 8 -> set(7, 8, on); else -> set(14 - i, 8, on) }
        if (i < 7) set(SIDE - 1 - i, 8, on) else set(8, SIDE - 15 + i, on)
    }
    set(SIDE - 8, 8, true)
    val data = bytesOf(text)
    val all = data + checks(data)
    var at = 0
    var right = SIDE - 1
    var up = true
    while (right > 0) {
        if (right == 6) right--
        for (step in 0 until SIDE) for (column in right downTo right - 1) {
            val row = if (up) SIDE - 1 - step else step
            if (fixed[row][column]) continue
            val bit = at / 8 < all.size && all[at / 8] shr (7 - at % 8) and 1 == 1
            dark[row][column] = bit != ((row + column) % 2 == 0)
            at++
        }
        up = !up
        right -= 2
    }
    return dark
}

/** Dark on white in every theme, with the light border a camera needs. */
@Composable
internal fun QrCode(text: String, modifier: Modifier = Modifier) {
    // Drawing up the code is real work, so it happens away from the screen. Its place is kept meanwhile.
    val made by produceState<Result<Array<BooleanArray>?>?>(null, text) { value = null; value = withContext(Dispatchers.Default) { Result.success(qr(text)) } }
    val squares = made?.getOrNull()
    if (made != null && squares == null) return
    Box(modifier.fillMaxWidth().padding(Gutter), Alignment.Center) {
        Canvas(Modifier.background(Color.White, Corner).padding(22.dp).size(174.dp).semantics { contentDescription = if (squares == null) "Making the QR code" else "QR code for $text" }) {
            if (squares == null) return@Canvas
            // Whole pixels, so that no light line shows between two dark squares.
            val one = kotlin.math.floor(size.width / SIDE)
            val edge = kotlin.math.floor((size.width - one * SIDE) / 2)
            for ((y, row) in squares.withIndex()) for ((x, on) in row.withIndex()) if (on) drawRect(Color.Black, Offset(edge + x * one, edge + y * one), Size(one, one))
        }
    }
}
