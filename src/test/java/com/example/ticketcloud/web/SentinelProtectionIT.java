package com.example.ticketcloud.web;

import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.circuitbreaker.CircuitBreakerStrategy;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.common.resilience.SentinelGuard;
import com.example.ticketcloud.common.resilience.SentinelRuleConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 验证 Sentinel 单体限流（429 RATE_LIMITED）与回源熔断降级（503 TEMPORARILY_UNAVAILABLE）（TASK-16B）。 */
@SpringBootTest
@AutoConfigureMockMvc
class SentinelProtectionIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SentinelRuleConfig sentinelRuleConfig;

    @Autowired
    private SentinelGuard sentinelGuard;

    @AfterEach
    void restoreRules() {
        sentinelRuleConfig.resetDefaultRules();
    }

    @Test
    void seatMapEndpointShouldReturn429WhenQpsExceeded() throws Exception {
        // 将座位图接口 QPS 阈值收紧为 0，确保请求必然触发限流
        FlowRule strictRule = new FlowRule(SentinelRuleConfig.RESOURCE_SEAT_MAP_READ);
        strictRule.setGrade(RuleConstant.FLOW_GRADE_QPS);
        strictRule.setCount(0);
        FlowRuleManager.loadRules(List.of(strictRule));

        mockMvc.perform(get("/api/v1/sessions/1/seats"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
    }

    @Test
    void fallbackResourceShouldTripCircuitBreakerAndReturn503WithoutCallingDownstream() {
        DegradeRule strictDegrade = new DegradeRule(SentinelRuleConfig.RESOURCE_SEAT_MAP_FALLBACK);
        strictDegrade.setGrade(CircuitBreakerStrategy.ERROR_RATIO.getType());
        strictDegrade.setCount(0.5);
        strictDegrade.setMinRequestAmount(2);
        strictDegrade.setStatIntervalMs(10_000);
        strictDegrade.setTimeWindow(5);
        DegradeRuleManager.loadRules(List.of(strictDegrade));

        AtomicInteger downstreamCalls = new AtomicInteger(0);

        // 连续 2 次底层异常，满足最小请求数且异常比例 100% >= 50%，触发熔断
        for (int i = 0; i < 2; i++) {
            assertThrows(RuntimeException.class, () -> sentinelGuard.execute(
                    SentinelRuleConfig.RESOURCE_SEAT_MAP_FALLBACK,
                    () -> {
                        downstreamCalls.incrementAndGet();
                        throw new IllegalStateException("Simulated DB timeout");
                    }
            ));
        }
        assertEquals(2, downstreamCalls.get());

        // 熔断开启后，第 3 次直接快速失败返回 503 TEMPORARILY_UNAVAILABLE，不再调用下游
        BusinessConflictException degraded = assertThrows(
                BusinessConflictException.class,
                () -> sentinelGuard.execute(
                        SentinelRuleConfig.RESOURCE_SEAT_MAP_FALLBACK,
                        () -> {
                            downstreamCalls.incrementAndGet();
                            return "should-not-run";
                        }
                )
        );
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, degraded.getErrorCode());
        assertEquals(2, downstreamCalls.get(), "熔断状态下不应继续访问下游数据库");
    }
}
