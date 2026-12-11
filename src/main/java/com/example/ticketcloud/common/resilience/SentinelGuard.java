package com.example.ticketcloud.common.resilience;

import com.alibaba.csp.sentinel.Entry;
import com.alibaba.csp.sentinel.SphU;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.common.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/** 封装 Sentinel 资源保护、业务异常指标上报与统一错误码转换（429 / 503）。 */
@Component
public class SentinelGuard {

    private final SentinelRuleConfig sentinelRuleConfig;

    public SentinelGuard(SentinelRuleConfig sentinelRuleConfig) {
        this.sentinelRuleConfig = sentinelRuleConfig;
    }

    /** 以指定 Sentinel 资源名保护目标调用；限流转 429 RATE_LIMITED，熔断降级转 503 TEMPORARILY_UNAVAILABLE。 */
    public <T> T execute(String resourceName, Supplier<T> action) {
        if (!sentinelRuleConfig.isEnabled()) {
            return action.get();
        }
        Entry entry = null;
        try {
            entry = SphU.entry(resourceName);
            return action.get();
        } catch (DegradeException ex) {
            throw new BusinessConflictException("服务熔断降级中，请稍后重试", ErrorCode.TEMPORARILY_UNAVAILABLE);
        } catch (BlockException ex) {
            throw new BusinessConflictException("请求过于频繁，请稍后重试", ErrorCode.RATE_LIMITED);
        } catch (RuntimeException ex) {
            if (!(ex instanceof BusinessConflictException)) {
                Tracer.traceEntry(ex, entry);
            }
            throw ex;
        } finally {
            if (entry != null) {
                entry.exit();
            }
        }
    }
}
