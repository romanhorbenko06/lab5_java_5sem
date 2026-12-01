package ua.kpi.comsys.polyglot.java;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

import org.jspecify.annotations.Nullable;

public class JavaRateRepository {
    public static final String MODULE_CODE = "FX-RISK-25";

    static final long MIN_DELAY_MS = 150;
    static final long MAX_DELAY_MS = 250;

    private final Map<String, BigDecimal> rates;

    public JavaRateRepository() {
        Map<String, BigDecimal> direct = Map.of(
                "USD/UAH", new BigDecimal("41.50"),
                "EUR/UAH", new BigDecimal("45.20"),
                "GBP/UAH", new BigDecimal("52.80"),
                "PLN/UAH", new BigDecimal("10.45"),
                "EUR/USD", new BigDecimal("1.0890"),
                "GBP/USD", new BigDecimal("1.2720"),
                "USD/PLN", new BigDecimal("3.9700"));

        Map<String, BigDecimal> all = new HashMap<>();
        direct.forEach((pair, rate) -> {
            all.put(pair, rate);
            String[] currencies = pair.split("/");
            all.put(key(currencies[1], currencies[0]), BigDecimal.ONE.divide(rate, MathContext.DECIMAL64));
        });
        this.rates = Map.copyOf(all);
    }

    public @Nullable BigDecimal findExchangeRate(String from, String to) {
        Objects.requireNonNull(from, "Source currency required");
        Objects.requireNonNull(to, "Target currency required");

        simulateDatabaseLatency();

        return rates.get(key(from, to));
    }

    public RateFeePolicy getFeePolicy(String clientTier) {
        return new RateFeePolicy(new BigDecimal("0.01"), "VIP".equalsIgnoreCase(clientTier));
    }

    private static String key(String from, String to) {
        return from.toUpperCase(Locale.ROOT) + "/" + to.toUpperCase(Locale.ROOT);
    }

    private static void simulateDatabaseLatency() {
        long delay = ThreadLocalRandom.current().nextLong(MIN_DELAY_MS, MAX_DELAY_MS + 1);
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Exchange rate lookup was interrupted", e);
        }
    }
}
