package ua.kpi.comsys.polyglot.kotlin

import java.math.BigDecimal
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import kotlinx.coroutines.*
import kotlinx.coroutines.future.future
import ua.kpi.comsys.polyglot.java.ConversionRequest
import ua.kpi.comsys.polyglot.java.JavaRateRepository

class CurrencyRiskProcessor(
    private val repository: JavaRateRepository
) : AutoCloseable {

    private val LoomDispatcher = Executors.newVirtualThreadPerTaskExecutor().asCoroutineDispatcher()

    private val facadeScope = CoroutineScope(SupervisorJob() + LoomDispatcher)

    suspend fun processBatchConversions(
        requests: List<ConversionRequest>,
        fallbackRate: BigDecimal,
        clientTier: String = DEFAULT_CLIENT_TIER
    ): List<BigDecimal> = coroutineScope {
        val feePolicy = repository.getFeePolicy(clientTier)
        val feeMultiplier = BigDecimal.ONE.add(feePolicy.feePercent())

        requests.map { req ->
            async(LoomDispatcher) {
                val rate: BigDecimal = repository.findExchangeRate(req.sourceCurrency(), req.targetCurrency())
                    ?: fallbackRate
                val baseAmount = req.amount().multiply(rate)
                baseAmount.multiply(feeMultiplier)
            }
        }.awaitAll()
    }

    @JvmOverloads
    @Throws(IllegalArgumentException::class)
    fun convertBatchAsync(
        requests: List<ConversionRequest>,
        fallbackRate: BigDecimal = BigDecimal.ONE,
        clientTier: String = DEFAULT_CLIENT_TIER
    ): CompletableFuture<List<BigDecimal>> {
        require(fallbackRate > BigDecimal.ZERO) { "Fallback rate must be positive" }
        require(clientTier.isNotBlank()) { "Client tier must not be blank" }

        return facadeScope.future {
            processBatchConversions(requests, fallbackRate, clientTier)
        }
    }

    override fun close() {
        facadeScope.cancel()
        LoomDispatcher.close()
    }

    companion object {
        const val DEFAULT_CLIENT_TIER = "STANDARD"

        @JvmStatic
        @JvmOverloads
        fun create(repository: JavaRateRepository = JavaRateRepository()): CurrencyRiskProcessor =
            CurrencyRiskProcessor(repository)
    }
}
