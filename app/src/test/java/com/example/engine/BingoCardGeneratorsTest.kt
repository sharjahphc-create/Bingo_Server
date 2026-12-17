package com.example.engine

import com.example.domain.model.BingoFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BingoCardGeneratorsTest {

    @Test
    fun bingo75Generator_producesValidDistinctCardsAndAccurateLabels() {
        val random = Random(42)
        val fingerprints = HashSet<String>()

        repeat(100) {
            val card = Bingo75CardGenerator.generateCard(random)
            assertEquals(BingoFormat.BALL_75, card.format)
            assertTrue("Generated 75-ball card must pass validation", Bingo75CardGenerator.validateGrid(card.grid))
            assertEquals(0, card.grid[2][2])
            assertFalse("90-ball validator must reject 75-ball grid", Bingo90CardGenerator.validateGrid(card.grid))
            fingerprints.add(card.fingerprint)

            // Round-trip serialization check
            val decoded = BingoCardSerializer.decodeGrid(card.serializedNumbers)
            assertEquals(card.grid, decoded)
        }

        assertEquals(100, fingerprints.size)
        assertEquals("B-1", Bingo75CardGenerator.formatCallLabel(1))
        assertEquals("I-16", Bingo75CardGenerator.formatCallLabel(16))
        assertEquals("N-38", Bingo75CardGenerator.formatCallLabel(38))
        assertEquals("G-55", Bingo75CardGenerator.formatCallLabel(55))
        assertEquals("O-75", Bingo75CardGenerator.formatCallLabel(75))
    }

    @Test
    fun bingo90Generator_producesValidUKTicketsAndRejectsInvalidGrids() {
        val random = Random(9090)
        val fingerprints = HashSet<String>()

        repeat(100) {
            val card = Bingo90CardGenerator.generateCard(random)
            assertEquals(BingoFormat.BALL_90, card.format)
            assertTrue("Generated 90-ball ticket must pass structural validation", Bingo90CardGenerator.validateGrid(card.grid))
            assertFalse("75-ball validator must reject 90-ball grid", Bingo75CardGenerator.validateGrid(card.grid))
            assertEquals(3, card.grid.size)
            assertTrue(card.grid.all { row -> row.size == 9 && row.count { it != 0 } == 5 })
            fingerprints.add(card.fingerprint)
        }

        assertEquals(100, fingerprints.size)
        assertEquals("1", Bingo90CardGenerator.formatCallLabel(1))
        assertEquals("90", Bingo90CardGenerator.formatCallLabel(90))
    }

    @Test
    fun formatEngine_drawsUncalledNumbersWithoutRepeats() {
        val random = Random(7)
        val called = HashSet<Int>()

        repeat(75) {
            val next = BingoFormatEngine.drawRandomUncalledNumber(BingoFormat.BALL_75, called, random)
            assertNotNull(next)
            assertTrue(next!! in 1..75)
            assertTrue("Number must never repeat", called.add(next))
        }
        assertEquals(null, BingoFormatEngine.drawRandomUncalledNumber(BingoFormat.BALL_75, called, random))
    }
}
