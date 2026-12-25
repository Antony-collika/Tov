package com.example.byokchat.browser

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

internal class NativeEngineSlot(
    private val freeHandle: (Long) -> Unit,
) {
    private val lock = ReentrantReadWriteLock()
    private var currentHandle: Long = 0L

    fun <T> useCurrent(block: (Long) -> T): T =
        lock.read { block(currentHandle) }

    fun replaceWith(newHandle: Long) {
        lock.write {
            val supersededHandle = currentHandle
            currentHandle = newHandle
            if (supersededHandle != 0L && supersededHandle != newHandle) {
                freeHandle(supersededHandle)
            }
        }
    }
}
