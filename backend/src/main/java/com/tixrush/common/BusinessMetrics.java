package com.tixrush.common;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * The numbers the monitoring dashboard shows about the BUSINESS (Spring already measures the technical
 * ones: requests, latency, errors, memory, database pool). Prometheus reads them at /actuator/prometheus:
 *
 *   tixrush_orders_total{outcome="held|sold_out|too_busy|rate_limited|no_pass|conflict|invalid|error|replayed"}
 *                       every buy attempt and how it ended ("orders per second" during a rush)
 *   tixrush_payments_total{outcome="paid|expired|cancelled"}
 *   tixrush_gate_scans_total{result="admitted|already_used|wrong_event|void|invalid"}
 */
@Component
public class BusinessMetrics {

    private final MeterRegistry registry;

    public BusinessMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void order(String outcome) {
        registry.counter("tixrush.orders", "outcome", outcome).increment();
    }

    public void payment(String outcome) {
        registry.counter("tixrush.payments", "outcome", outcome).increment();
    }

    public void gateScan(String result) {
        registry.counter("tixrush.gate.scans", "result", result.toLowerCase()).increment();
    }

    /** How a failed buy ended, from the exception the buy path threw. */
    public static String orderOutcome(RuntimeException e) {
        String name = e.getClass().getSimpleName();
        return switch (name) {
            case "SoldOutException" -> "sold_out";
            case "TooBusyException" -> "too_busy";
            case "RateLimitedException" -> "rate_limited";
            case "ForbiddenException" -> "no_pass"; // a waiting-room sale, and it's not your turn
            case "ConflictException" -> "conflict";  // e.g. that seat was just taken, over the 4-ticket limit
            case "BadRequestException", "NotFoundException" -> "invalid";
            default -> "error";
        };
    }
}
