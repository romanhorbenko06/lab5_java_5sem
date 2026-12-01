package ua.kpi.comsys.java;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import ua.kpi.comsys.polyglot.java.ConversionRequest;
import ua.kpi.comsys.polyglot.java.JavaRateRepository;
import ua.kpi.comsys.polyglot.kotlin.CurrencyRiskProcessor;
import ua.kpi.comsys.polyglot.kotlin.JavaRateRepositoryExtensionsKt;

@Timeout(10)
class HybridInteropTest {

    private static final List<ConversionRequest> REQUESTS = List.of(
            new ConversionRequest("USD", "UAH", new BigDecimal("100")),
            new ConversionRequest("JPY", "UAH", new BigDecimal("100")));

    @Test
    void extensionFunctionIsStaticMethodOfKtClass() throws NoSuchMethodException {
        var repo = new JavaRateRepository();

        assertEquals("[PROVIDER: FX-RISK-25]", JavaRateRepositoryExtensionsKt.formattedHeader(repo));

        Method method = JavaRateRepositoryExtensionsKt.class.getMethod("formattedHeader", JavaRateRepository.class);
        assertTrue(Modifier.isStatic(method.getModifiers()));
    }

    @Test
    void factoryIsCallableWithoutCompanion() throws NoSuchMethodException {
        try (var withRepo = CurrencyRiskProcessor.create(new JavaRateRepository());
             var withDefaults = CurrencyRiskProcessor.create()) {
            assertNotNull(withRepo);
            assertNotNull(withDefaults);
        }

        assertTrue(Modifier.isStatic(CurrencyRiskProcessor.class.getMethod("create").getModifiers()));
        assertTrue(Modifier.isStatic(
                CurrencyRiskProcessor.class.getMethod("create", JavaRateRepository.class).getModifiers()));
    }

    @Test
    void jvmOverloadsGenerateAllFacadeVariants() {
        long overloads = Arrays.stream(CurrencyRiskProcessor.class.getMethods())
                .filter(m -> m.getName().equals("convertBatchAsync"))
                .count();

        assertEquals(3, overloads);
    }

    @Test
    void facadeDeclaresIllegalArgumentException() throws NoSuchMethodException {
        Method method = CurrencyRiskProcessor.class.getMethod("convertBatchAsync", List.class);

        assertArrayEquals(new Class<?>[]{IllegalArgumentException.class}, method.getExceptionTypes());
    }

    @Test
    void defaultArgumentsUseFallbackRateOneAndStandardTier() {
        try (var service = CurrencyRiskProcessor.create()) {
            CompletableFuture<List<BigDecimal>> future = service.convertBatchAsync(REQUESTS);
            List<BigDecimal> result = future.join();

            assertEquals(0, new BigDecimal("4191.50").compareTo(result.get(0)));
            assertEquals(0, new BigDecimal("101").compareTo(result.get(1)));
        }
    }

    @Test
    void explicitArgumentsOverrideDefaults() {
        try (var service = CurrencyRiskProcessor.create()) {
            List<BigDecimal> result = service.convertBatchAsync(REQUESTS, new BigDecimal("0.28"), "VIP").join();

            assertEquals(0, new BigDecimal("28.28").compareTo(result.get(1)));
        }
    }

    @Test
    void invalidArgumentsAreRejectedSynchronously() {
        try (var service = CurrencyRiskProcessor.create()) {
            assertThrows(IllegalArgumentException.class,
                    () -> service.convertBatchAsync(REQUESTS, BigDecimal.ZERO));
            assertThrows(IllegalArgumentException.class,
                    () -> service.convertBatchAsync(REQUESTS, BigDecimal.ONE, "  "));
        }
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void nullFromJavaIsRejectedAtKotlinBoundary() {
        try (var service = CurrencyRiskProcessor.create()) {
            assertThrows(NullPointerException.class, () -> service.convertBatchAsync(null));
        }
    }

    @Test
    void hybridAppRunsEndToEnd() {
        assertDoesNotThrow(() -> HybridApp.main(new String[0]));
    }
}
