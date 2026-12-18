package com.example.ticketcloud.application;

import com.example.ticketcloud.common.resilience.DistributedJobLock;
import com.example.ticketcloud.common.service.DatabaseTimeService;
import com.example.ticketcloud.waitlist.mapper.TicketWaitlistMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/** 候补队列扫描与释放唤醒任务：队首不可满足时不阻塞后续候选，同时提供定时兜底扫描（TASK-21）。 */
@Component
public class WaitlistScanJob {

    private static final Logger log = LoggerFactory.getLogger(WaitlistScanJob.class);

    private final TicketWaitlistMapper ticketWaitlistMapper;
    private final WaitlistMatchingService waitlistMatchingService;
    private final DatabaseTimeService databaseTimeService;
    private final DistributedJobLock distributedJobLock;
    private final boolean scanEnabled;
    private final int batchSize;
    private final long timeBudgetMs;

    @Autowired
    public WaitlistScanJob(
            TicketWaitlistMapper ticketWaitlistMapper,
            WaitlistMatchingService waitlistMatchingService,
            DatabaseTimeService databaseTimeService,
            DistributedJobLock distributedJobLock,
            @Value("${ticket.waitlist.scan.enabled:true}") boolean scanEnabled,
            @Value("${ticket.waitlist.scan.batch-size:100}") int batchSize,
            @Value("${ticket.waitlist.scan.time-budget-ms:3000}") long timeBudgetMs) {
        this.ticketWaitlistMapper = ticketWaitlistMapper;
        this.waitlistMatchingService = waitlistMatchingService;
        this.databaseTimeService = databaseTimeService;
        this.distributedJobLock = distributedJobLock;
        this.scanEnabled = scanEnabled;
        this.batchSize = Math.max(1, batchSize);
        this.timeBudgetMs = Math.max(200L, timeBudgetMs);
    }

    public WaitlistScanJob(
            TicketWaitlistMapper ticketWaitlistMapper,
            WaitlistMatchingService waitlistMatchingService,
            DatabaseTimeService databaseTimeService,
            boolean scanEnabled,
            int batchSize,
            long timeBudgetMs) {
        this(ticketWaitlistMapper, waitlistMatchingService, databaseTimeService, null, scanEnabled, batchSize, timeBudgetMs);
    }

    /** 按 created_at ASC, id ASC 顺序尝试撮合指定场次的候补队列，单条失败或不可满足不阻塞后续候选。 */
    public int matchSessionWaitlists(Long sessionId) {
        if (sessionId == null || sessionId <= 0) {
            return 0;
        }
        long deadline = System.currentTimeMillis() + timeBudgetMs;
        List<Long> candidateIds = ticketWaitlistMapper.findWaitingIdsBySession(sessionId, batchSize);
        int fulfilled = 0;
        for (Long waitlistId : candidateIds) {
            if (System.currentTimeMillis() > deadline) {
                log.info("场次候补扫描达到单轮时间预算，剩余留待下轮继续: sessionId={}, fulfilled={}", sessionId, fulfilled);
                break;
            }
            try {
                if (waitlistMatchingService.tryMatchSingleWaitlist(waitlistId)) {
                    fulfilled++;
                }
            } catch (Exception ex) {
                log.error("单条候补撮合异常（跳过继续处理后续候选）: sessionId={}, waitlistId={}", sessionId, waitlistId, ex);
            }
        }
        return fulfilled;
    }

    /** 定时兜底扫描：清理已到期候补，并补偿扫描存在 WAITING 候补的活跃场次。 */
    @Scheduled(fixedDelayString = "${ticket.waitlist.scan.interval-ms:15000}")
    public void scheduledSweep() {
        if (!scanEnabled) {
            return;
        }
        Runnable task = () -> {
            try {
                LocalDateTime now = databaseTimeService.currentUtcTime();
                List<Long> expiredIds = ticketWaitlistMapper.findExpiredWaitingIds(now, batchSize);
                for (Long waitlistId : expiredIds) {
                    try {
                        waitlistMatchingService.tryMatchSingleWaitlist(waitlistId);
                    } catch (Exception ex) {
                        log.error("定时清理到期候补失败: waitlistId={}", waitlistId, ex);
                    }
                }

                List<Long> activeSessions = ticketWaitlistMapper.findActiveWaitingSessionIds(20);
                for (Long sessionId : activeSessions) {
                    matchSessionWaitlists(sessionId);
                }
            } catch (Exception ex) {
                log.warn("候补定时兜底扫描本轮跳过: reason={}", ex.getMessage());
            }
        };
        if (distributedJobLock != null) {
            distributedJobLock.runWithLock("waitlist-sweep", 30L, task);
        } else {
            task.run();
        }
    }
}
