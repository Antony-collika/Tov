package com.example.byokchat.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class SseCancelTest {

    @Test(timeout = 30_000)
    fun cancellingMidStreamThrowsCancellationException() = runBlocking {
        val server = ServerSocket(0)
        val firstEvent = CountDownLatch(1)
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    val out = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                    val payload = "data: {\"hello\":1}\n\n"
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n")
                    out.write(payload.toByteArray(Charsets.UTF_8).size.toString(16) + "\r\n")
                    out.write(payload)
                    out.write("\r\n")
                    out.flush()
                    Thread.sleep(10_000)
                }
            } catch (_: Exception) {
            }
        }.also { it.isDaemon = true; it.start() }
        try {
            val thrown = AtomicReference<Throwable?>(null)
            val job = launch(Dispatchers.IO) {
                try {
                    Http.client.sseFlow(
                        Request.Builder().url("http://127.0.0.1:${server.localPort}/").build(),
                    ).collect { firstEvent.countDown() }
                } catch (e: Throwable) {
                    thrown.set(e)
                }
            }
            assertTrue("no SSE event arrived", firstEvent.await(10, TimeUnit.SECONDS))
            job.cancel()
            job.join()
            val error = thrown.get()
            assertTrue(
                "expected CancellationException on Stop, got ${error?.javaClass?.simpleName}: ${error?.message}",
                error is CancellationException,
            )
        } finally {
            runCatching { server.close() }
            serverThread.join(2_000)
        }
    }
}
