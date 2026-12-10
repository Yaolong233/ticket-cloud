package com.example.ticketcloud.inventory.cache;

import jakarta.annotation.PreDestroy;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/** 懒加载并管理 Redisson 客户端生命周期，Redis 不可达时自动退避降级而不阻断应用启动。 */
@Component
public class RedissonClientHolder {

    private static final Logger log = LoggerFactory.getLogger(RedissonClientHolder.class);
    private static final long RETRY_COOLDOWN_MS = 10_000L;

    private final boolean enabled;
    private final String host;
    private final int port;
    private final AtomicLong nextRetryAt = new AtomicLong(0L);
    private volatile RedissonClient client;

    public RedissonClientHolder(
            @Value("${ticket.seat-map.cache.enabled:true}") boolean enabled,
            @Value("${spring.data.redis.host:localhost}") String host,
            @Value("${spring.data.redis.port:6379}") int port) {
        this.enabled = enabled;
        this.host = host;
        this.port = port;
    }

    public Optional<RedissonClient> getClient() {
        if (!enabled) {
            return Optional.empty();
        }
        RedissonClient current = this.client;
        if (current != null && !current.isShutdown()) {
            return Optional.of(current);
        }
        long now = System.currentTimeMillis();
        if (now < nextRetryAt.get()) {
            return Optional.empty();
        }
        synchronized (this) {
            if (this.client != null && !this.client.isShutdown()) {
                return Optional.of(this.client);
            }
            if (System.currentTimeMillis() < nextRetryAt.get()) {
                return Optional.empty();
            }
            try {
                Config config = new Config();
                config.useSingleServer()
                        .setAddress("redis://" + host + ":" + port)
                        .setConnectTimeout(1000)
                        .setTimeout(1000)
                        .setRetryAttempts(1)
                        .setConnectionMinimumIdleSize(1)
                        .setConnectionPoolSize(8);
                this.client = Redisson.create(config);
                return Optional.of(this.client);
            } catch (Exception ex) {
                nextRetryAt.set(System.currentTimeMillis() + RETRY_COOLDOWN_MS);
                log.warn("Redisson 连接失败，将自动降级为进程内信号量保护: host={}, port={}, reason={}",
                        host, port, ex.getMessage());
                return Optional.empty();
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        RedissonClient current = this.client;
        if (current != null && !current.isShutdown()) {
            current.shutdown();
        }
    }
}
