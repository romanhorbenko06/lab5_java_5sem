package ua.kpi.comsys.java;

import ua.kpi.comsys.polyglot.java.*;
import ua.kpi.comsys.polyglot.kotlin.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class HybridApp {
    public static void main(String[] args) {
        System.out.println("=== Java 25 - Kotlin Polyglot Interop Application ===");

        var repo = new JavaRateRepository();

        String badge = JavaRateRepositoryExtensionsKt.formattedHeader(repo);
        System.out.println("Extension Result: " + badge);

        List<ConversionRequest> requests = List.of(
                new ConversionRequest("USD", "UAH", new BigDecimal("100")),
                new ConversionRequest("EUR", "USD", new BigDecimal("250")),
                new ConversionRequest("GBP", "UAH", new BigDecimal("40")),
                new ConversionRequest("UAH", "PLN", new BigDecimal("1000")),
                new ConversionRequest("JPY", "UAH", new BigDecimal("5000")));

        try (var service = CurrencyRiskProcessor.create(repo)) {
            long start = System.currentTimeMillis();
            CompletableFuture<List<BigDecimal>> future = service.convertBatchAsync(requests);

            var result = future.join();
            long elapsed = System.currentTimeMillis() - start;
            System.out.println("Processed result; " + result);

            for (int i = 0; i < requests.size(); i++) {
                ConversionRequest request = requests.get(i);
                System.out.printf("  %s %s -> %s: %s%n",
                        request.amount(), request.sourceCurrency(), request.targetCurrency(),
                        result.get(i).setScale(2, RoundingMode.HALF_EVEN));
            }
            System.out.printf("%d requests processed in %d ms (one lookup takes 150-250 ms)%n",
                    requests.size(), elapsed);

            var vipResult = service.convertBatchAsync(requests, new BigDecimal("0.28"), "VIP").join();
            System.out.println("VIP result with fallback 0.28: " + vipResult);

            try {
                service.convertBatchAsync(requests, BigDecimal.ZERO);
            } catch (IllegalArgumentException e) {
                System.out.println("Rejected by Kotlin facade: " + e.getMessage());
            }
        }
    }
}
