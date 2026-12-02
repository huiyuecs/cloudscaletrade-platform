package com.cloudscaletrade;
import java.math.BigDecimal;
import java.util.UUID;
public record OrderView(UUID id, UUID accountId, String symbol, String side, long quantity,
                        String status, BigDecimal executionPrice, String rejectionReason) {}
