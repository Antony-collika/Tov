package com.example.byokchat.browser

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NativeEngineSlotTest {

    private val freedHandles = CopyOnWriteArrayList<Long>()
    private val slot = NativeEngineSlot { handle -> freedHandles += handle }

    @Test
    fun emptySlotReadsZeroAndInstallingFreesNothing() {
        assertEquals(0L, slot.useCurrent { it })
        slot.replaceWith(11L)
        assertEquals(11L, slot.useCurrent { it })
        assertTrue(freedHandles.isEmpty())
    }

    @Test
    fun replacingFreesTheSupersededHandleExactlyOnce() {
        slot.replaceWith(11L)
        slot.replaceWith(22L)
        slot.replaceWith(33L)
        assertEquals(listOf(11L, 22L), freedHandles.toList())
        assertEquals(33L, slot.useCurrent { it })
    }

    @Test
    fun replacingWithZeroClosesAndRepeatedCloseFreesNothingMore() {
        slot.replaceWith(11L)
        slot.replaceWith(0L)
        slot.replaceWith(0L)
        slot.replaceWith(0L)
        assertEquals(listOf(11L), freedHandles.toList())
        assertEquals(0L, slot.useCurrent { it })
    }

    @Test
    fun reinstallingTheCurrentHandleDoesNotFreeIt() {
        slot.replaceWith(11L)
        slot.replaceWith(11L)
        assertTrue(freedHandles.isEmpty())
        assertEquals(11L, slot.useCurrent { it })
        slot.replaceWith(0L)
        assertEquals(listOf(11L), freedHandles.toList())
    }

    @Test
    fun replaceWaitsForAnInFlightReaderAndFreesOnlyAfterItFinishes() {
        slot.replaceWith(11L)
        val readerInside = CountDownLatch(1)
        val releaseReader = CountDownLatch(1)
        val readerSaw = CopyOnWriteArrayList<Long>()
        val reader = Thread {
            slot.useCurrent { handle ->
                readerSaw += handle
                readerInside.countDown()
                releaseReader.await(10, TimeUnit.SECONDS)
            }
        }
        val replacer = Thread { slot.replaceWith(22L) }
        reader.start()
        assertTrue(readerInside.await(10, TimeUnit.SECONDS))
        replacer.start()
        Thread.sleep(200)
        assertTrue(replacer.isAlive)
        assertTrue(freedHandles.isEmpty())
        releaseReader.countDown()
        reader.join(10_000)
        replacer.join(10_000)
        assertFalse(reader.isAlive)
        assertFalse(replacer.isAlive)
        assertEquals(listOf(11L), readerSaw.toList())
        assertEquals(listOf(11L), freedHandles.toList())
        assertEquals(22L, slot.useCurrent { it })
    }

    @Test
    fun readerFailurePropagatesAndDoesNotWedgeTheSlot() {
        slot.replaceWith(11L)
        try {
            slot.useCurrent { throw IllegalStateException("reader failed") }
            fail("expected the reader failure to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("reader failed", expected.message)
        }
        slot.replaceWith(22L)
        assertEquals(listOf(11L), freedHandles.toList())
        assertEquals(22L, slot.useCurrent { it })
    }

    @Test
    fun freeFailurePropagatesButTheNewHandleStaysInstalled() {
        val failingSlot = NativeEngineSlot { handle ->
            freedHandles += handle
            throw IllegalStateException("free failed")
        }
        failingSlot.replaceWith(11L)
        try {
            failingSlot.replaceWith(22L)
            fail("expected the free failure to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("free failed", expected.message)
        }
        assertEquals(22L, failingSlot.useCurrent { it })
        try {
            failingSlot.replaceWith(33L)
            fail("expected the free failure to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("free failed", expected.message)
        }
        assertEquals(listOf(11L, 22L), freedHandles.toList())
        assertEquals(33L, failingSlot.useCurrent { it })
    }

    @Test
    fun concurrentReadersAndRepeatedReplacesFreeEveryHandleOnce() {
        val installedHandles = (1L..100L).toList()
        val seenHandles = ConcurrentHashMap.newKeySet<Long>()
        val stopReaders = CountDownLatch(1)
        val readers = (1..8).map {
            Thread {
                while (stopReaders.count > 0L) {
                    seenHandles += slot.useCurrent { handle -> handle }
                }
            }
        }
        readers.forEach { it.start() }
        installedHandles.forEach { slot.replaceWith(it) }
        slot.replaceWith(0L)
        stopReaders.countDown()
        readers.forEach { it.join(10_000) }
        readers.forEach { assertFalse(it.isAlive) }
        assertEquals(installedHandles, freedHandles.sorted())
        assertTrue(seenHandles.all { it == 0L || it in installedHandles })
        assertEquals(0L, slot.useCurrent { it })
    }
}
