package ua.kpi.comsys.polyglot.java;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConversionRequestTest {

    @Test
    void validRequestKeepsComponents() {
        var request = new ConversionRequest("USD", "UAH", new BigDecimal("10.50"));

        assertEquals("USD", request.sourceCurrency());
        assertEquals("UAH", request.targetCurrency());
        assertEquals(new BigDecimal("10.50"), request.amount());
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void nullSourceCurrencyIsRejected() {
        var error = assertThrows(NullPointerException.class,
                () -> new ConversionRequest(null, "UAH", BigDecimal.TEN));
        assertEquals("Source currency required", error.getMessage());
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void nullTargetCurrencyIsRejected() {
        var error = assertThrows(NullPointerException.class,
                () -> new ConversionRequest("USD", null, BigDecimal.TEN));
        assertEquals("Target currency required", error.getMessage());
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void nullAmountIsRejected() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> new ConversionRequest("USD", "UAH", null));
        assertEquals("Amount must be positive", error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.00", "-1", "-0.01"})
    void nonPositiveAmountIsRejected(String amount) {
        assertThrows(IllegalArgumentException.class,
                () -> new ConversionRequest("USD", "UAH", new BigDecimal(amount)));
    }

    @Test
    void recordsWithSameComponentsAreEqual() {
        assertEquals(
                new ConversionRequest("USD", "UAH", BigDecimal.ONE),
                new ConversionRequest("USD", "UAH", BigDecimal.ONE));
    }
}
