package com.example.ticketcloud.common.resilience;

import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.circuitbreaker.CircuitBreakerStrategy;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/** 集中注册 Sentinel 单体限流（FlowRule）与回源熔断降级（DegradeRule）规则。 */
@Component
public class SentinelRuleConfig {

    public static final String RESOURCE_SEAT_MAP_READ = "api:seat-map:read";
    public static final String RESOURCE_ORDER_PLACE = "api:order:place";
    public static final String RESOURCE_SEAT_MAP_FALLBACK = "seat-map:db-fallback";

    private final boolean enabled;
    private final double seatMapQps;
    private final double orderPlaceQps;
    private final double fallbackExceptionRatio;
    private final int fallbackMinRequests;
    private final int fallbackStatIntervalMs;
    private final int fallbackTimeWindowSeconds;

    public SentinelRuleConfig(
            @Value("${ticket.sentinel.enabled:true}") boolean enabled,
            @Value("${ticket.sentinel.seat-map-qps:200}") double seatMapQps,
            @Value("${ticket.sentinel.order-place-qps:50}") double orderPlaceQps,
            @Value("${ticket.sentinel.fallback-exception-ratio:0.5}") double fallbackExceptionRatio,
            @Value("${ticket.sentinel.fallback-min-requests:10}") int fallbackMinRequests,
            @Value("${ticket.sentinel.fallback-stat-interval-ms:10000}") int fallbackStatIntervalMs,
            @Value("${ticket.sentinel.fallback-time-window-seconds:5}") int fallbackTimeWindowSeconds) {
        this.enabled = enabled;
        this.seatMapQps = seatMapQps;
        this.orderPlaceQps = orderPlaceQps;
        this.fallbackExceptionRatio = fallbackExceptionRatio;
        this.fallbackMinRequests = fallbackMinRequests;
        this.fallbackStatIntervalMs = fallbackStatIntervalMs;
        this.fallbackTimeWindowSeconds = fallbackTimeWindowSeconds;
    }

    public boolean isEnabled() {
        return enabled;
    }

    @PostConstruct
    public void resetDefaultRules() {
        if (!enabled) {
            FlowRuleManager.loadRules(List.of());
            DegradeRuleManager.loadRules(List.of());
            return;
        }
        FlowRule seatMapRule = new FlowRule(RESOURCE_SEAT_MAP_READ);
        seatMapRule.setGrade(RuleConstant.FLOW_GRADE_QPS);
        seatMapRule.setCount(seatMapQps);

        FlowRule orderPlaceRule = new FlowRule(RESOURCE_ORDER_PLACE);
        orderPlaceRule.setGrade(RuleConstant.FLOW_GRADE_QPS);
        orderPlaceRule.setCount(orderPlaceQps);

        FlowRuleManager.loadRules(List.of(seatMapRule, orderPlaceRule));

        DegradeRule fallbackDegradeRule = new DegradeRule(RESOURCE_SEAT_MAP_FALLBACK);
        fallbackDegradeRule.setGrade(CircuitBreakerStrategy.ERROR_RATIO.getType());
        fallbackDegradeRule.setCount(fallbackExceptionRatio);
        fallbackDegradeRule.setMinRequestAmount(fallbackMinRequests);
        fallbackDegradeRule.setStatIntervalMs(fallbackStatIntervalMs);
        fallbackDegradeRule.setTimeWindow(fallbackTimeWindowSeconds);

        DegradeRuleManager.loadRules(List.of(fallbackDegradeRule));
    }
}
