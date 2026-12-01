package ua.kpi.comsys.polyglot.java;

import java.math.BigDecimal;

public record RateFeePolicy(BigDecimal feePercent, boolean isVip) {}
