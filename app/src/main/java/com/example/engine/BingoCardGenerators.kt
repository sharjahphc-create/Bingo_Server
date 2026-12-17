package com.example.engine

import com.example.domain.model.BingoFormat
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/**
 * Generated Bingo card representation before persistence.
 * For 75-ball: 5 rows x 5 columns (0 at [2][2] represents FREE space).
 * For 90-ball: 3 rows x 9 columns (0 represents blank cell; exactly 5 numbers per row, 15 total).
 */
data class GeneratedBingoCard(
    val format: BingoFormat,
    val grid: List<List<Int>>,
    val serializedNumbers: String,
    val fingerprint: String
)

/**
 * Contract for format-specific Bingo rules.
 * 75-ball and 90-ball implementations remain strictly separated (HANDOVER Section 3.4).
 */
interface BingoFormatGenerator {
    val format: BingoFormat
    val validRange: IntRange
    fun generateCard(random: Random): GeneratedBingoCard
    fun validateGrid(grid: List<List<Int>>): Boolean
    fun formatCallLabel(number: Int): String
}

object BingoCardSerializer {
    private val json = Json { encodeDefaults = true }

    fun encodeGrid(grid: List<List<Int>>): String = json.encodeToString(grid)

    fun decodeGrid(serialized: String): List<List<Int>> =
        json.decodeFromString(serialized)

    fun computeFingerprint(format: BingoFormat, grid: List<List<Int>>): String {
        val canonical = buildString {
            append(format.name)
            append(':')
            grid.forEachIndexed { r, row ->
                if (r > 0) append('|')
                append(row.joinToString(","))
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Dedicated 75-ball Bingo card generator & validator.
 * Column rules:
 * - B (col 0): 1..15 (5 distinct numbers)
 * - I (col 1): 16..30 (5 distinct numbers)
 * - N (col 2): 31..45 (4 distinct numbers + center [2][2] = 0 FREE)
 * - G (col 3): 46..60 (5 distinct numbers)
 * - O (col 4): 61..75 (5 distinct numbers)
 */
object Bingo75CardGenerator : BingoFormatGenerator {
    override val format: BingoFormat = BingoFormat.BALL_75
    override val validRange: IntRange = 1..75

    private val columnLetters = listOf("B", "I", "N", "G", "O")
    private val columnRanges = listOf(
        1..15,
        16..30,
        31..45,
        46..60,
        61..75
    )

    override fun generateCard(random: Random): GeneratedBingoCard {
        val columns = columnRanges.mapIndexed { colIndex, range ->
            val pool = range.toMutableList()
            pool.shuffle(random)
            val chosen = pool.take(5).toMutableList()
            if (colIndex == 2) {
                chosen[2] = 0 // Center FREE space
            }
            chosen
        }

        val grid = List(5) { row ->
            List(5) { col -> columns[col][row] }
        }
        val serialized = BingoCardSerializer.encodeGrid(grid)
        val fingerprint = BingoCardSerializer.computeFingerprint(format, grid)
        return GeneratedBingoCard(format, grid, serialized, fingerprint)
    }

    override fun validateGrid(grid: List<List<Int>>): Boolean {
        if (grid.size != 5 || grid.any { it.size != 5 }) return false
        if (grid[2][2] != 0) return false

        val seen = HashSet<Int>(24)
        for (col in 0 until 5) {
            val range = columnRanges[col]
            for (row in 0 until 5) {
                val value = grid[row][col]
                if (row == 2 && col == 2) continue
                if (value !in range) return false
                if (!seen.add(value)) return false
            }
        }
        return seen.size == 24
    }

    override fun formatCallLabel(number: Int): String {
        require(number in validRange) { "75-ball number must be in 1..75, got $number" }
        val colIndex = (number - 1) / 15
        return "${columnLetters[colIndex]}-$number"
    }
}

/**
 * Dedicated 90-ball Bingo ticket generator & validator (3 rows x 9 columns).
 * Standard UK / International 90-ball ticket rules:
 * - Total numbers: 15 distinct numbers.
 * - Each of the 3 rows contains exactly 5 numbers and 4 blanks (0).
 * - Each of the 9 columns contains 1, 2, or 3 numbers (never 0).
 * - Column ranges: col 0 = 1..9, col 1 = 10..19, ..., col 7 = 70..79, col 8 = 80..90.
 * - Numbers in every column are sorted in strictly ascending order from top row to bottom row.
 */
object Bingo90CardGenerator : BingoFormatGenerator {
    override val format: BingoFormat = BingoFormat.BALL_90
    override val validRange: IntRange = 1..90

    private val columnRanges = listOf(
        1..9,
        10..19,
        20..29,
        30..39,
        40..49,
        50..59,
        60..69,
        70..79,
        80..90
    )

    override fun generateCard(random: Random): GeneratedBingoCard {
        // 1. Distribute 15 numbers across 9 columns: start with 1 per column (9), add 6 more (max 3/col)
        val colCounts = IntArray(9) { 1 }
        var remaining = 6
        while (remaining > 0) {
            val col = random.nextInt(9)
            if (colCounts[col] < 3) {
                colCounts[col]++
                remaining--
            }
        }

        // 2. Assign row slots for each column so every row receives exactly 5 numbers.
        // Assign 3-count columns first (all 3 rows), then 2-count columns, then 1-count columns,
        // greedily balancing row capacities (max 5 per row).
        val occupancy = Array(3) { BooleanArray(9) }
        val rowRemaining = IntArray(3) { 5 }

        val colsByCountDesc = (0 until 9).shuffled(random).sortedByDescending { colCounts[it] }
        for (col in colsByCountDesc) {
            val needed = colCounts[col]
            val availableRows = (0 until 3)
                .filter { rowRemaining[it] > 0 }
                .shuffled(random)
                .sortedByDescending { rowRemaining[it] }
            for (i in 0 until needed) {
                val r = availableRows[i]
                occupancy[r][col] = true
                rowRemaining[r]--
            }
        }

        // 3. Fill occupied cells per column with sorted distinct numbers from the column's range
        val grid = Array(3) { IntArray(9) }
        for (col in 0 until 9) {
            val rowsForCol = (0 until 3).filter { occupancy[it][col] }
            val pool = columnRanges[col].toMutableList()
            pool.shuffle(random)
            val chosenSorted = pool.take(rowsForCol.size).sorted()
            rowsForCol.forEachIndexed { idx, row ->
                grid[row][col] = chosenSorted[idx]
            }
        }

        val gridList = grid.map { it.toList() }
        check(validateGrid(gridList)) { "Generated 90-ball card failed structural invariant check." }
        val serialized = BingoCardSerializer.encodeGrid(gridList)
        val fingerprint = BingoCardSerializer.computeFingerprint(format, gridList)
        return GeneratedBingoCard(format, gridList, serialized, fingerprint)
    }

    override fun validateGrid(grid: List<List<Int>>): Boolean {
        if (grid.size != 3 || grid.any { it.size != 9 }) return false

        // Every row must have exactly 5 non-zero numbers
        for (row in 0 until 3) {
            if (grid[row].count { it != 0 } != 5) return false
        }

        val seen = HashSet<Int>(15)
        for (col in 0 until 9) {
            val range = columnRanges[col]
            var prev = 0
            var colCount = 0
            for (row in 0 until 3) {
                val value = grid[row][col]
                if (value == 0) continue
                if (value !in range) return false
                if (value <= prev) return false // Strictly ascending top-to-bottom
                if (!seen.add(value)) return false
                prev = value
                colCount++
            }
            if (colCount !in 1..3) return false
        }
        return seen.size == 15
    }

    override fun formatCallLabel(number: Int): String {
        require(number in validRange) { "90-ball number must be in 1..90, got $number" }
        return number.toString()
    }
}

object BingoFormatEngine {
    private val secureKotlinRandom: Random = SecureRandom().asKotlinRandom()

    fun generatorFor(format: BingoFormat): BingoFormatGenerator = when (format) {
        BingoFormat.BALL_75 -> Bingo75CardGenerator
        BingoFormat.BALL_90 -> Bingo90CardGenerator
    }

    fun generateUniqueCard(
        format: BingoFormat,
        existingFingerprints: Set<String>,
        random: Random = secureKotlinRandom,
        maxAttempts: Int = 100
    ): GeneratedBingoCard {
        val generator = generatorFor(format)
        repeat(maxAttempts) {
            val candidate = generator.generateCard(random)
            if (candidate.fingerprint !in existingFingerprints) {
                return candidate
            }
        }
        throw IllegalStateException("Unable to generate a unique ${format.label} card after $maxAttempts attempts.")
    }

    fun drawRandomUncalledNumber(
        format: BingoFormat,
        alreadyCalled: Set<Int>,
        random: Random = secureKotlinRandom
    ): Int? {
        val generator = generatorFor(format)
        val remaining = generator.validRange.filter { it !in alreadyCalled }
        if (remaining.isEmpty()) return null
        return remaining[random.nextInt(remaining.size)]
    }
}
