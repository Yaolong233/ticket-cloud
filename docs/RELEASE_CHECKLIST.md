# Ticket Cloud · 全量发布验证检查单（M1 ~ M3）

本检查单用于 **M1 ~ M3 全量发版（TASK-25）** 的上线前门禁、容器编排联调、核心业务冒烟、故障降级验收与上线后数据对账。所有 `[ ]` 项均通过后方可放量。

---

## 1. 发版前代码与构建门禁

- [ ] **Git 工作区与分支状态**：`main` 分支无未提交临时文件，版本号与镜像标签 `APP_IMAGE_TAG` 已明确标记（例如 `m3-20261216`）。
- [ ] **单元测试与核心组件验证**：
  ```bash
  ./mvnw test -Dtest=ContiguousSeatSelectorTest,SeatMapServiceTest,TaskDeliveryTest,OutboxCanalRelayTest,StaticResourcesHttpIT
  ```
- [ ] **全量集成测试（需 MySQL 8.4 + Redis 7 运行）**：
  ```bash
  ./mvnw test
  ```
- [ ] **生产配置安全检查**：
  - `deploy/.env` 已替换全部默认口令，且未提交到 Git 仓库；
  - `SPRING_PROFILES_ACTIVE=prod` 已启用；
  - `ticket.dev-endpoints.enabled=false`（生产禁用 `/api/dev/**`）；
  - Cookie 安全属性生效：`HttpOnly; Secure; SameSite=Lax`。

---

## 2. 数据库迁移与容器编排验证

- [ ] **空库全量初始化（`001` ~ `010`）**：
  - 使用 `deploy/compose.yml` 全新数据卷拉起 `mysql`、`redis`、`canal-server`、`app`、`nginx`；
  - 校验 10 个 SQL 脚本全部按序执行，`SHOW TABLES` 包含：`app_user`、`ticket_show`、`ticket_session`、`ticket_session_seat`、`ticket_order`、`ticket_order_item`、`ticket_user_quota`、`ticket_waitlist`、`event_outbox`。
- [ ] **MySQL Binlog 配置检查**（供 Canal CDC 实时监听）：
  ```sql
  SHOW VARIABLES WHERE Variable_name IN ('log_bin', 'binlog_format', 'binlog_row_image');
  -- 期望：log_bin=ON, binlog_format=ROW, binlog_row_image=FULL
  ```
- [ ] **增量升级备份与回退演练**：
  - 已按 [OPERATIONS.md §3](OPERATIONS.md) 完成 `mysqldump --single-transaction` 一致性备份，并在独立库 `ticket_cloud_restore` 恢复校验表行数；
  - 确认旧版应用镜像标签仍保留在宿主机/镜像仓库，可按 [OPERATIONS.md §6](OPERATIONS.md) 随时回退。
- [ ] **容器健康检查与 TLS 入口**：
  - `docker compose ps` 中 `mysql`、`redis`、`canal-server`、`app`、`nginx` 全部为 `running / healthy`；
  - `http://<host>` 返回 `301` 跳转至 `https://<host>`；
  - `https://<host>/api/dev/shows/1` 返回 `404`。

---

## 3. M1 核心交易闭环验收

- [ ] **认证与 CSRF**：用户注册、登录、退出、`/api/v1/auth/me` 正常；写接口缺失/错误 `X-CSRF-TOKEN` 返回 `403 CSRF_INVALID`；普通用户访问 `/api/v1/admin/**` 返回 `403 ADMIN_REQUIRED`。
- [ ] **公开目录可见性**：纯草稿演出不出现在 `GET /api/v1/shows`；场次发布为 `PUBLISHED` 后立即可见。
- [ ] **手动选座与防超卖**：
  - 同座并发下单仅 1 人成功，其余返回 `409 SEAT_UNAVAILABLE`；
  - 交叉选座（`[A, B]` vs `[B, A]`）按 `seat_id ASC` 排锁无死锁；
  - 同一用户同场次购买超 `max_buy_limit` 返回 `409 QUOTA_EXCEEDED`。
- [ ] **下单幂等性**：相同 `(user_id, Idempotency-Key)` 重复提交返回原订单且不重复锁座；同 Key 不同载荷返回 `409 IDEMPOTENCY_CONFLICT`。
- [ ] **支付、取消与超时关单**：模拟支付成功座位转 `SOLD`；取消订单或到期超时自动释放座位回 `AVAILABLE` 并归还 `ticket_user_quota.held_count`。

---

## 4. M2 高并发读与流量防护验收

- [ ] **自动连座选座**：`AUTO` 模式按 `zoneCode + seatCount` 优先分配同排同段连续座位，不跨过道分段，按排号与位置顺序择优。
- [ ] **紧凑位图与 Redis 双 Key 缓存**：
  - 管理后台调用 `POST /api/v1/admin/sessions/{id}/preheat` 完成静态布局（24h）、动态位图（3s）及 Lua 库存预热；
  - `GET /api/v1/sessions/{id}/seats?format=compact` 返回 LSB-first Base64 BitMap，10,000 座动态载荷约 **1.63 KB**；
  - 下单/取消提交后（`afterCommit`），动态位图缓存立即失效，再次查询即时反映最新座位状态。
- [ ] **Sentinel 限流与回源熔断**：
  - 按 [perf/README.md](../perf/README.md) 压测触发限流返回统一 `429 RATE_LIMITED`；
  - 模拟停止 Redis，读路径通过单场/全局信号量受控回源 MySQL（超载返回 `503 TEMPORARILY_UNAVAILABLE`），下单路径平滑降级直连 MySQL 行锁事务不报错、不超卖。
- [ ] **Redis + Lua 原子预扣**：已预热场次高并发争抢同座时，未抢到者在 Lua 内存层快速返回 `409 SEAT_UNAVAILABLE`，无无效请求穿透到 MySQL。

---

## 5. M3 候补队列与可靠异步消息验收

- [ ] **候补登记与自动兑现**：
  - 售罄场次可提交候补单（`POST /api/v1/waitlists`），同一用户同场次重复候补受唯一约束与限购保护；
  - 已有订单取消或超时释放座位后，候补队列按 `created_at ASC, id ASC`（FIFO）自动匹配连续座位并生成待支付订单，候补单转 `FULFILLED`。
- [ ] **事务性 Outbox 原子性**：
  - 下单提交同事务写入 `event_outbox`（`ORDER_EXPIRY_DUE`）；关单释放座位同事务写入 `WAITLIST_WAKEUP`；事务回滚时无脏事件残留。
- [ ] **Canal CDC 中继 + 补偿发布器双通道**：
  - 正常运行时 `canal-server` 捕获 `event_outbox` `INSERT` Binlog 并毫秒级推送给 `OutboxDispatchCoordinator`；
  - 停止 `canal-server` 后，`OutboxCompensationPublisher` 按指数退避（$1\text{s} \to 2\text{s} \to 4\text{s} \dots \le 60\text{s}$）兜底扫表补发，零事件丢失。
- [ ] **RocketMQ 5.x 定时关单与幂等消费**（当 `TICKET_MESSAGING_ROCKETMQ_ENABLED=true`）：
  - `ORDER_EXPIRY_DUE` 携带原绝对 `expiresAt` 毫秒级定时时间戳投递；
  - 重复投递同一消息不触发重复释放或重复建单；非法版本/毒丸消息记录错误并 ACK 不阻塞队列；
  - 模拟关闭 RocketMQ 时，`OrderExpiryJob` 与 `WaitlistScanJob` 数据库扫描兜底无缝接管。

---

## 6. 发版后数据对账与回退判据

- [ ] **执行全量只读对账 SQL**：运行 [OPERATIONS.md §4](OPERATIONS.md) 中的 6 条对账查询（座位连续性、订单与明细一致、无孤儿锁座、限购账本一致、候补兑现关联一致、无积压/失败 Outbox），全部返回 **0 行**。
- [ ] **回退触发条件**：若出现任一交易不变量破坏（超卖/限购账本漂移）、核心接口 5xx 持续飙升或 P99 延迟异常退化，立即按 [OPERATIONS.md §6](OPERATIONS.md) 回退应用容器镜像并保留数据现场。
