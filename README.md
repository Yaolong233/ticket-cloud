# Ticket Cloud · 高并发在线演出票务系统

一个面向 **万座级演出场次、强一致防超卖与高并发削峰** 场景的在线票务交易系统，基于 **Java 21 + Spring Boot 4.1.2 + MyBatis + MySQL 8.4 + Redis 7 / Redisson + Lua + Sentinel + Canal CDC + RocketMQ 5.x** 构建，提供完整的前后端交互闭环（用户购票端 + 管理后台）、容器化编排与压测脚本。

---

## 1. 系统架构总览

```mermaid
flowchart TB
    Client["用户端 / 管理后台<br/>(SPA + Canvas 座位图 + UUID 幂等键)"]
    Nginx["Nginx 1.27<br/>TLS 终止 / 静态资源 / 反向代理"]

    subgraph App["Spring Boot 4.1.2 应用服务"]
        Sec["Spring Security<br/>Session Cookie + CSRF + RBAC"]
        Sent["Sentinel 流量防卫<br/>热点限流 (429) / 回源熔断 (503)"]
        ReadPath["读链路: SeatMapService<br/>LSB-first BitMap 紧凑编码"]
        WritePath["写链路: OrderCreationService<br/>手动选座 / 自动连座 / 候补撮合"]
        Jobs["定时兜底扫描<br/>OrderExpiryJob / WaitlistScanJob<br/>OutboxCompensationPublisher"]
        Consumers["RocketMQ 幂等消费者<br/>OrderExpiryConsumer / WaitlistWakeupConsumer"]
    end

    subgraph Cache["Redis 7 + Redisson"]
        BitMapCache["双 Key 座位图缓存<br/>静态布局 24h + 动态位图 3s"]
        LuaStock["Lua 原子库存预扣<br/>热门场次内存层快速挡峰"]
    end

    subgraph DB["MySQL 8.4 (InnoDB · ROW Binlog)"]
        CoreTables["核心交易表<br/>show / session / session_seat<br/>order / order_item / user_quota / waitlist"]
        OutboxTable["event_outbox<br/>本地事务消息表"]
    end

    Canal["Canal CDC Server<br/>实时订阅 Binlog"]
    MQ["RocketMQ 5.x<br/>毫秒级绝对定时消息 + 即时事件"]

    Client --> Nginx --> Sec --> Sent
    Sent --> ReadPath
    Sent --> WritePath
    ReadPath -->|优先命中| BitMapCache
    ReadPath -.->|受控信号量回源| CoreTables
    WritePath -->|已预热场次预扣| LuaStock
    WritePath -->|强一致行锁事务| CoreTables
    WritePath -->|同事务原子写入| OutboxTable
    WritePath -.->|afterCommit 精准失效| BitMapCache

    OutboxTable -->|ROW Binlog| Canal
    Canal -->|实时中继| MQ
    Jobs -.->|Canal/MQ 故障兜底补发| OutboxTable
    MQ --> Consumers --> CoreTables
    Jobs -.->|Broker 宕机兜底| CoreTables
```

---

## 2. 核心工程亮点与技术 Trade-off

### 2.1 强一致防超卖与零死锁设计（M1）
- **物理座次即唯一真相源**：每场次的每个物理座位对应 `ticket_session_seat` 一行记录，通过状态机 `AVAILABLE -> HELD -> SOLD`（以及 `HELD -> AVAILABLE` 释放）流转，从根源避免“库存总数与实际座位脱节”。
- **全局统一锁序消除交叉选座死锁**：下单加锁前强制按 `seat_id ASC` 排序执行 `SELECT ... FOR UPDATE`，彻底消灭并发交叉选座（`[1, 2]` vs `[2, 1]`）导致的循环等待死锁。
- **每人每场限购账本（`ticket_user_quota`）防并发超买与间隙锁死锁**：
  - 独立维护 `(user_id, session_id)` 的 `held_count`（待支付）与 `paid_count`（已支付），避免在 `ticket_order` 上做范围聚合统计引发幻读或大范围间隙锁；
  - 首次购票先执行 `INSERT IGNORE` 初始化零值行，再精准行锁更新，消除并发首次下单时的 Gap Lock 死锁；
  - 下单事务内对 `ticket_session` 仅加 `FOR SHARE` 共享锁（允许同场次高并发买不同座，仅与管理端停售/修改互斥），并将幂等查询改为非锁定 `SELECT` + `UK(user_id, idempotency_key)` 唯一约束兜底，根除 InnoDB 间隙锁冲突。
- **全链路请求幂等**：前端按选座意图生成 UUID `Idempotency-Key`，后端以 `(user_id, idempotency_key)` 唯一约束 + 请求哈希校验实现“重试返回原订单、同 Key 改载荷返回 `409 IDEMPOTENCY_CONFLICT`”。

### 2.2 万座级紧凑位图与高并发读优化（M2）
- **静态布局与动态状态彻底分离**：将每个场次 10,000 座的静态坐标/票价（24h 缓存）与动态可售状态（3s 缓存）拆分；动态状态采用 **LSB-first BitMap + Base64** 编码（1 bit 表示 1 座），单次刷新动态载荷从 **~2.0 MB 压缩至 1.63 KB（压缩率 > 99%）**。
- **事务提交后精准失效 + 缓存击穿保护**：交易提交注册 `TransactionSynchronization.afterCommit` 异步/即时删除动态位图缓存，避免“事务未提交先删缓存”引发脏读；缓存未命中时通过 Redisson 单飞重建锁 + 单场/全局信号量受控回源 MySQL，防缓存击穿与雪崩。
- **Sentinel 流量防卫**：针对座位图查询与下单入口配置 QPS 限流（统一返回 `429 RATE_LIMITED`）及异常降级熔断（返回 `503 TEMPORARILY_UNAVAILABLE`），保护数据库不被突发流量击穿。
- **Redis + Lua 热门场次原子预扣削峰**：管理员一键预热（`API-23`）后，抢票请求先在 Redis 单线程内通过 Lua 脚本原子校验并预扣座位与限购额度，未抢到者毫秒级拦截返回 `409`；Redis 不可用时自动平滑降级直连 MySQL 行锁事务，保障系统高可用。
- **自动连座选座算法**：基于场次物理分区/排/过道段（`zone_code, row_no, segment_no, position_no`），优先在同一过道段内寻找连续空座，不跨过道拆分同行人。

### 2.3 候补队列与双通道可靠异步消息（M3）
- **候补自动兑现（FIFO）**：售罄场次支持用户登记候补（`ticket_waitlist`），当有订单取消或超时释放座位时，按 `created_at ASC, id ASC` 严格先到先得自动匹配连座并创建待支付订单，复用 `OrderCreationService` 强一致事务与限购约束。
- **Transactional Outbox + Canal CDC + 补偿发布器双通道**：
  - 建单与关单在同一个本地数据库事务中写入 `event_outbox`（`ORDER_EXPIRY_DUE` / `WAITLIST_WAKEUP`），彻底消除“DB 提交成功但 MQ 发送失败”的双写不一致；
  - 正常链路通过 **Canal Server 监听 MySQL ROW Binlog** 毫秒级捕获新事件并投递，消除高频轮询数据库压力；
  - Canal 断连或重启期间由 `OutboxCompensationPublisher` 指数退避（$1\text{s} \to 2\text{s} \to 4\text{s} \dots \le 60\text{s}$）兜底扫表补发，零事件丢失。
- **RocketMQ 5.x 毫秒级绝对定时关单 + 数据库扫描兜底**：
  - `ORDER_EXPIRY_DUE` 携带订单原绝对到期时间戳（`setDeliveryTimestamp`）投递至 RocketMQ 5.x，实现精准到期关单；
  - 消费端严格校验 `schemaVersion`（毒丸消息记录并 ACK 不阻塞队列），下游调用幂等关单与候补唤醒，重复投递无副作用；
  - 若 RocketMQ 整体不可用，系统自动由 `OrderExpiryJob` 与 `WaitlistScanJob` 定时扫描兜底，核心交易零中断。

---

## 3. 10,000 座场次性能与压测设计对照

压测脚本与执行方式见 [perf/README.md](perf/README.md) 及 [perf/seat-map-load.js](perf/seat-map-load.js)。

| 对比维度 | 常规 JSON 方案（M1 基线） | 紧凑 BitMap + Redis + Lua 方案（M2/M3） | 收益说明 |
|---|---|---|---|
| **10,000 座单次刷新载荷** | ~2.0 MB（全量座位对象数组） | 静态布局 24h 缓存 + **1.63 KB** 动态位图（1,250 B 原始字节） | 动态网络传输体积降低 **99%+** |
| **缓存失效一致性** | 每次直连 DB | `afterCommit` 删缓存 + 3s 短 TTL 兜底 + 单飞锁防击穿 | 兼顾高吞吐与秒级最终一致 |
| **50 并发争抢同一热门座** | 50 请求全部进入 MySQL 竞争行锁 | Lua 原子预扣拦截 49 个无效请求，仅 1 个进入 MySQL 落库 | 大幅降低 DB 行锁争用与连接池耗尽风险 |
| **突发流量过载保护** | 拖垮连接池引发雪崩 | Sentinel 限流（`429`）+ 回源信号量（`503`） | 保障核心链路稳态响应 |
| **订单超时关单时效** | 定时轮询分钟级/十秒级延迟 | Outbox + Canal CDC + RocketMQ 5.x 绝对定时投递 + DB 兜底 | 精准到期释放库存并即时唤醒候补队列 |

---

## 4. 里程碑演进进度

| 里程碑 | 范围 | 核心交付 | 状态 |
|---|---|---|---|
| **M1** | TASK-01 ~ TASK-12 | 认证/CSRF/RBAC、演出/场次/万座初始化、防超卖锁序下单、限购账本、幂等、支付/取消/超时关单、用户端 & 管理端页面、Docker Compose + Nginx TLS | ✅ 已完成 |
| **M2** | TASK-13 ~ TASK-17（含 16B/16C） | 自动连座选座、LSB-first BitMap 紧凑座位图、Redis 双 Key 缓存 + Redisson、Sentinel 限流熔断、Redis+Lua 原子预扣、前端位图渲染与 k6 压测脚本 | ✅ 已完成 |
| **M3** | TASK-18 ~ TASK-25 | 候补登记与 FIFO 自动兑现、Transactional Outbox + Canal CDC Binlog 实时中继 + 补偿发布器、RocketMQ 5.x 定时关单与幂等消费、发布检查单与运维手册 | ✅ 已完成 |
| **M3+** | TASK-26 ~ TASK-28 | Caffeine 本地 L1 缓存（防 Redis 热 Key）、Spring Session + Redis 无状态化 & 分布式任务锁、热门场次 RocketMQ 异步建单削峰（`202 Accepted`） | ✅ 已完成 |

---

## 5. 快速启动

### 5.1 容器化一键部署（推荐，M1 ~ M3 全套编排）

```bash
cd deploy
cp env.example .env
# 按需修改 .env 中的数据库口令；如需启用 RocketMQ 5.x，将 TICKET_MESSAGING_ROCKETMQ_ENABLED 设为 true

mkdir -p certs
openssl req -x509 -nodes -days 365 -newkey rsa:2048 \
  -keyout certs/server.key \
  -out certs/server.crt \
  -subj "/CN=localhost"

docker compose --env-file .env up -d --build
```

启动后访问：
- **用户购票端**：`https://localhost/`
- **管理后台**：`https://localhost/admin.html`（注册账号后在数据库中将 `app_user.role` 设为 `ADMIN` 即可登录）

### 5.2 本地开发运行与自动化测试

```bash
# 运行不依赖外部 MySQL/Redis 的核心单元测试与静态资源测试
./mvnw test -Dtest=ContiguousSeatSelectorTest,SeatMapServiceTest,TaskDeliveryTest,OutboxCanalRelayTest,StaticResourcesHttpIT

# 启动本地 MySQL 8.4 与 Redis 7 后，运行全量集成测试
./mvnw test

# 本地开发模式启动应用（默认关闭 Canal/RocketMQ 强依赖，开箱即用）
./mvnw spring-boot:run
```

---

## 6. 工程文档索引

- **架构与演进设计**：[docs/01_ARCHITECTURE.md](docs/01_ARCHITECTURE.md)
- **数据模型与不变量设计**：[docs/02_DATA_DESIGN.md](docs/02_DATA_DESIGN.md)
- **REST API 契约规范**：[docs/03_API_SPEC.md](docs/03_API_SPEC.md)
- **详细设计与算法实现**：[docs/04_DETAILED_DESIGN.md](docs/04_DETAILED_DESIGN.md)
- **研发路线图（TASK-01 ~ TASK-28）**：[docs/05_DEV_ROADMAP.md](docs/05_DEV_ROADMAP.md)
- **部署与运维恢复手册**：[docs/OPERATIONS.md](docs/OPERATIONS.md)
- **全量发布验证检查单**：[docs/RELEASE_CHECKLIST.md](docs/RELEASE_CHECKLIST.md)
- **万座压测指南**：[perf/README.md](perf/README.md)
