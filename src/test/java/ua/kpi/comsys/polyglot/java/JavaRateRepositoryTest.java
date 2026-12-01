package ua.kpi.comsys.polyglot.java;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

class JavaRateRepositoryTest {

    private final JavaRateRepository repository = new JavaRateRepository();

    @Test
    void knownPairReturnsRate() {
        assertEquals(new BigDecimal("41.50"), repository.findExchangeRate("USD", "UAH"));
        assertEquals(new BigDecimal("1.0890"), repository.findExchangeRate("EUR", "USD"));
    }

    @Test
    void inversePairIsDerivedFromDirectRate() {
        BigDecimal expected = BigDecimal.ONE.divide(new BigDecimal("41.50"), MathContext.DECIMAL64);

        assertEquals(expected, repository.findExchangeRate("UAH", "USD"));
    }

    @Test
    void currencyCodesAreCaseInsensitive() {
        assertEquals(new BigDecimal("41.50"), repository.findExchangeRate("usd", "uah"));
    }

    @Test
    void unknownPairReturnsNull() {
        assertNull(repository.findExchangeRate("JPY", "UAH"));
        assertNull(repository.findExchangeRate("USD", "USD"));
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void nullArgumentsAreRejected() {
        assertThrows(NullPointerException.class, () -> repository.findExchangeRate(null, "UAH"));
        assertThrows(NullPointerException.class, () -> repository.findExchangeRate("USD", null));
    }

    @Test
    void lookupBlocksWithinConfiguredLatency() {
        for (int i = 0; i < 5; i++) {
            long start = System.nanoTime();
            repository.findExchangeRate("USD", "UAH");
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertTrue(elapsedMs >= JavaRateRepository.MIN_DELAY_MS, "too fast: " + elapsedMs);
            assertTrue(elapsedMs < JavaRateRepository.MAX_DELAY_MS + 100, "too slow: " + elapsedMs);
        }
    }

    @Test
    void interruptedLookupRestoresInterruptFlag() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(IllegalStateException.class, () -> repository.findExchangeRate("USD", "UAH"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void feePolicyIsNeverNullAndDetectsVip() {
        RateFeePolicy standard = repository.getFeePolicy("STANDARD");
        RateFeePolicy vip = repository.getFeePolicy("vip");

        assertEquals(new BigDecimal("0.01"), standard.feePercent());
        assertFalse(standard.isVip());
        assertTrue(vip.isVip());
    }

    @Test
    void moduleCodeMatchesSpecification() {
        assertEquals("FX-RISK-25", JavaRateRepository.MODULE_CODE);
    }
}
