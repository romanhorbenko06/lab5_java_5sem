package ua.kpi.comsys.polyglot.kotlin

import java.math.BigDecimal
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import ua.kpi.comsys.polyglot.java.ConversionRequest
import ua.kpi.comsys.polyglot.java.JavaRateRepository

@Timeout(10)
class CurrencyRiskProcessorTest {

    private class RecordingRepository(
        private val rates: Map<String, BigDecimal>,
        private val delayMs: Long = 0,
        private val failOn: String? = null
    ) : JavaRateRepository() {
        val threads = ConcurrentLinkedQueue<Thread>()
        val inFlight = AtomicInteger()
        val maxInFlight = AtomicInteger()

        override fun findExchangeRate(from: String, to: String): BigDecimal? {
            threads += Thread.currentThread()
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
            try {
                if (from == failOn) throw IllegalStateException("Database is down")
                if (delayMs > 0) Thread.sleep(delayMs)
                return rates["$from/$to"]
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    private fun request(from: String, to: String, amount: String) =
        ConversionRequest(from, to, BigDecimal(amount))

    private fun assertAmount(expected: String, actual: BigDecimal) =
        assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected but was $actual")

    @Test
    fun `known rate is multiplied by amount and fee`() = runBlocking {
        val repo = RecordingRepository(mapOf("USD/UAH" to BigDecimal("40")))

        CurrencyRiskProcessor(repo).use { processor ->
            val result = processor.processBatchConversions(listOf(request("USD", "UAH", "10")), BigDecimal.ONE)

            assertAmount("404", result.single())
        }
    }

    @Test
    fun `unknown rate falls back to fallbackRate`() = runBlocking {
        val repo = RecordingRepository(emptyMap())

        CurrencyRiskProcessor(repo).use { processor ->
            val result = processor.processBatchConversions(listOf(request("JPY", "UAH", "200")), BigDecimal("0.5"))

            assertAmount("101", result.single())
        }
    }

    @Test
    fun `results keep the order of requests`() = runBlocking {
        val rates = (1..50).associate { "C$it/UAH" to BigDecimal(it) }
        val repo = RecordingRepository(rates, delayMs = 5)
        val requests = (1..50).map { request("C$it", "UAH", "100") }

        CurrencyRiskProcessor(repo).use { processor ->
            val result = processor.processBatchConversions(requests, BigDecimal.ONE)

            result.forEachIndexed { index, value -> assertAmount("${(index + 1) * 101}", value) }
        }
    }

    @Test
    fun `empty batch gives empty result`() = runBlocking {
        CurrencyRiskProcessor(RecordingRepository(emptyMap())).use { processor ->
            assertTrue(processor.processBatchConversions(emptyList(), BigDecimal.ONE).isEmpty())
        }
    }

    @Test
    fun `every lookup runs on its own virtual thread`() = runBlocking {
        val repo = RecordingRepository(emptyMap(), delayMs = 20)
        val requests = List(20) { request("USD", "UAH", "1") }

        CurrencyRiskProcessor(repo).use { processor ->
            processor.processBatchConversions(requests, BigDecimal.ONE)
        }

        assertEquals(20, repo.threads.size)
        assertTrue(repo.threads.all { it.isVirtual }, "all lookups must run on virtual threads")
        assertEquals(20, repo.threads.toSet().size, "virtual thread per task")
    }

    @Test
    fun `lookups run in parallel`() = runBlocking {
        val repo = RecordingRepository(emptyMap(), delayMs = 200)
        val requests = List(100) { request("USD", "UAH", "1") }

        CurrencyRiskProcessor(repo).use { processor ->
            val elapsed = measureTimeMillis { processor.processBatchConversions(requests, BigDecimal.ONE) }

            assertTrue(elapsed < 2_000, "batch took $elapsed ms")
        }
        assertEquals(100, repo.maxInFlight.get())
    }

    @Test
    fun `real repository batch takes one lookup time, not the sum`() {
        val requests = List(30) { request("EUR", "UAH", "10") }

        CurrencyRiskProcessor.create().use { processor ->
            val elapsed = measureTimeMillis { processor.convertBatchAsync(requests).join() }

            assertTrue(elapsed < 1_500, "batch took $elapsed ms")
        }
    }

    @Test
    fun `failure in one lookup fails the future`() {
        val repo = RecordingRepository(emptyMap(), failOn = "BAD")
        val requests = listOf(request("USD", "UAH", "1"), request("BAD", "UAH", "1"))

        CurrencyRiskProcessor(repo).use { processor ->
            val error = assertThrows(CompletionException::class.java) {
                processor.convertBatchAsync(requests).join()
            }
            assertInstanceOf(IllegalStateException::class.java, error.cause)
        }
    }

    @Test
    fun `facade completes on a virtual thread with default arguments`() {
        val repo = RecordingRepository(mapOf("USD/UAH" to BigDecimal("40")))

        CurrencyRiskProcessor(repo).use { processor ->
            val result = processor.convertBatchAsync(listOf(request("USD", "UAH", "1"), request("X", "Y", "1"))).join()

            assertAmount("40.40", result[0])
            assertAmount("1.01", result[1])
        }
        assertTrue(repo.threads.all { it.isVirtual })
    }

    @Test
    fun `invalid facade arguments throw before any lookup`() {
        val repo = RecordingRepository(emptyMap())

        CurrencyRiskProcessor(repo).use { processor ->
            assertThrows(IllegalArgumentException::class.java) {
                processor.convertBatchAsync(listOf(request("USD", "UAH", "1")), BigDecimal("-1"))
            }
            assertThrows(IllegalArgumentException::class.java) {
                processor.convertBatchAsync(listOf(request("USD", "UAH", "1")), BigDecimal.ONE, "")
            }
        }
        assertTrue(repo.threads.isEmpty())
    }

    @Test
    fun `extension function formats header`() {
        assertEquals("[PROVIDER: FX-RISK-25]", JavaRateRepository().formattedHeader())
    }
}
