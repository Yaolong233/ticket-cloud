# 05 · Ticket-Core v1 研发任务清单（可执行开发手册）

基线：`main / 27c925d`。
本文档是日常开发的**唯一主线作战地图**。每个任务卡均明确列出：**目标**、**交付物清单（新建/修改哪些文件、类名、方法签名）**、**分步实现流程**以及**验收 Checklist（DoD）**。

关联文档：[01 架构与工程规范](01_ARCHITECTURE.md) · [02 数据与存储设计](02_DATA_DESIGN.md) · [03 接口契约](03_API_SPEC.md) · [04 核心业务详细设计](04_DETAILED_DESIGN.md)

---

## M1 · 交易闭环与首次发布（TASK-01 ~ TASK-12）

### [TASK-01] 实现统一关单写入、模拟支付事务及核心交易索引

- **估算**：2 天
- **前置依赖**：仓库基线
- **任务目标**：在 Service 层跑通“订单支付”和“订单关闭（取消/过期共用）”的数据库事务，消除用户额度并发初始化的间隙锁死锁隐患，并补齐防止锁整场座位的数据库索引。（注：本任务只写 SQL 与 Service 层，HTTP 接口在 TASK-02 接入）

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建 SQL]** `sql/008_trade_query_indexes.sql`
   - 从 [02_DATA_DESIGN.md §3.1](02_DATA_DESIGN.md) 复制两条 `ALTER TABLE` 语句：
     - `ticket_session_seat` 新增 `idx_seat_session_order_status (session_id, current_order_id, status)`（确保按订单释放或售出座位时只锁本单座位，不扫整场）。
     - `ticket_order` 新增 `idx_order_session_status_created (session_id, status, created_at, id)`。
2. **[修改已有]** `src/main/java/com/example/ticketcloud/booking/mapper/TicketUserQuotaMapper.java` & `TicketUserQuotaService.java`
   - 在 `TicketUserQuotaMapper` 新增原子初始化方法：
     ```java
     @Insert("""
         INSERT INTO ticket_user_quota (user_id, session_id, held_count, paid_count)
         VALUES (#{userId}, #{sessionId}, 0, 0)
         ON DUPLICATE KEY UPDATE held_count = held_count
         """)
     int ensureQuotaRowExists(@Param("userId") Long userId, @Param("sessionId") Long sessionId);
     ```
   - 修改 `TicketUserQuotaService.holdQuota(...)`：先调用 `ensureQuotaRowExists(userId, sessionId)`，再调用 `findByUserIdAndSessionIdForUpdate(userId, sessionId)` 锁定并校验 `held_count + paid_count + count <= maxBuyLimit`，删除原先“先查空行 `FOR UPDATE` 再 `insert`”的死锁隐患代码。
3. **[新建类]** `src/main/java/com/example/ticketcloud/application/OrderClosingService.java`
   - 提供 `@Transactional(propagation = Propagation.MANDATORY)` 的公共关单方法，供“用户取消”、“超时扫描关单”、“支付时发现已过期”三处共用：
     `public void closePendingOrderInTransaction(TicketOrder order, String targetStatus, LocalDateTime closedAt)`
   - 内部依次调用：
     1. `ticketOrderService.closePendingOrder(order.getId(), targetStatus, closedAt)`
     2. `ticketSessionSeatService.releaseHeldSeatsByOrder(order.getSessionId(), order.getId(), order.getSeatCount())`
     3. `ticketUserQuotaService.releaseQuota(order.getUserId(), order.getSessionId(), order.getSeatCount())`
     4. 更新内存对象：`order.setStatus(targetStatus); order.setClosedAt(closedAt);`
4. **[修改已有]** `src/main/java/com/example/ticketcloud/application/OrderCancellationService.java`
   - 移除 `ticketSessionService.findByIdForUpdate(sessionId)`（取消订单不再对场次加排他锁）；
   - 在锁定用户额度和订单、算出 `status`（`CANCELLED` 或 `EXPIRED`）后，改为直接调用 `orderClosingService.closePendingOrderInTransaction(order, status, now)`。
5. **[新建类]** `src/main/java/com/example/ticketcloud/application/OrderPaymentResult.java`
   - 定义支付结果 Record：`public record OrderPaymentResult(TicketOrder order, boolean expired) {}`（`expired = true` 表示支付时发现已到期，且已在事务内完成过期释放）。
6. **[新建类]** `src/main/java/com/example/ticketcloud/application/OrderPaymentService.java`
   - 提供 `@Transactional` 方法：`public OrderPaymentResult pay(Long orderId, Long userId)`
   - **分步实现流程**：
     1. 先无锁点查 `TicketOrder order = ticketOrderService.findByIdAndUserId(orderId, userId)`，若为 `null` 直接返回 `null`；
     2. 按固定顺序加排他锁：① `ticketUserQuotaService.lockQuota(userId, order.getSessionId())` → ② `order = ticketOrderService.findByIdAndUserIdForUpdate(orderId, userId)`（若为 `null` 返回 `null`）；
     3. 终态与幂等检查：
        - 若 `"PAID".equals(order.getStatus())`：直接返回 `new OrderPaymentResult(order, false)`；
        - 若 `!"PENDING_PAYMENT".equals(order.getStatus())`（如已是 `CANCELLED` 或 `EXPIRED`）：抛 `new BusinessConflictException("当前订单状态不允许支付")`；
     4. 读取数据库时间：`LocalDateTime now = databaseTimeService.currentUtcTime()`；
     5. 到期判定分支：
        - **已到期**（`!now.isBefore(order.getExpireTime())`，即 `now >= expire_time`）：调用 `orderClosingService.closePendingOrderInTransaction(order, "EXPIRED", now)`，然后**正常返回** `new OrderPaymentResult(order, true)`（严禁抛异常导致释放事务回滚！）；
        - **未到期**（`now.isBefore(order.getExpireTime())`）：依次执行 ① `ticketOrderService.markPendingOrderPaid(orderId, now)` → ② `ticketSessionSeatService.markHeldSeatsSoldByOrder(order.getSessionId(), orderId, order.getSeatCount())` → ③ `ticketUserQuotaService.moveHeldQuotaToPaid(userId, order.getSessionId(), order.getSeatCount())`，更新内存中 `order.setStatus("PAID"); order.setPaidAt(now);`，返回 `new OrderPaymentResult(order, false)`。
7. **[新建测试]** `src/test/java/com/example/ticketcloud/application/OrderPaymentServiceIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 在本地 MySQL 执行 `sql/008_trade_query_indexes.sql` 成功，`SHOW INDEX FROM ticket_session_seat` 能看到 `idx_seat_session_order_status`。
- [ ] 未到期的 `PENDING_PAYMENT` 订单调用 `pay()` 后：订单状态变为 `PAID` 且 `paid_at` 非空；关联座位变为 `SOLD` 且 `hold_until` 为 `null`；用户额度 `held_count` 减少、`paid_count` 增加。
- [ ] 已支付订单重复调用 `pay()`：返回 `expired = false`，且数据库 `paid_at` 时间保持首次支付时间不变。
- [ ] 到期时刻（`now >= expire_time`）调用 `pay()`：返回 `expired = true`，且数据库中订单已提交为 `EXPIRED`、座位已释放回 `AVAILABLE`、用户 `held_count` 已退还。

---

### [TASK-02] 接入模拟支付 HTTP 接口（API-14）

- **估算**：0.5 天
- **前置依赖**：TASK-01
- **任务目标**：在 `TicketOrderController` 中暴露 `POST /api/v1/orders/{id}/mock-payment` 接口，将 `OrderPaymentService.pay()` 的结果映射为符合 [03_API_SPEC.md API-14](03_API_SPEC.md) 的 HTTP 响应。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `src/main/java/com/example/ticketcloud/web/TicketOrderController.java`
   - 构造器注入 `OrderPaymentService`；
   - 新增端点方法：
     `@PostMapping("/api/v1/orders/{id}/mock-payment")`
     `public ResponseEntity<TicketOrderResponse> payOrder(@PathVariable("id") Long id, Authentication authentication)`
   - **分步实现流程**：
     1. 校验 `id <= 0` 时抛 `IllegalArgumentException`（或映射 400）；
     2. 从 `authentication` 查询当前登录 `AppUser`（不存在返回 401）；
     3. 调用 `OrderPaymentResult result = orderPaymentService.pay(id, user.getId())`；
     4. 若 `result == null`：返回 `ResponseEntity.notFound().build()`（404，含订单不存在或不属于当前用户）；
     5. 若 `result.expired()` 为 `true`（事务内已提交过期释放）：抛 `ResponseStatusException(HttpStatus.CONFLICT, "订单已过期")`（后续 TASK-05 统一升级为 `ORDER_EXPIRED` 错误信封）；
     6. 捕获 `BusinessConflictException` 映射为 HTTP `409 CONFLICT`；
     7. 正常支付或已支付幂等重试：返回 `ResponseEntity.ok(toResponse(result.order()))`（200）。
2. **[新建测试]** `src/test/java/com/example/ticketcloud/web/OrderPaymentHttpIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 本人有效待支付订单请求 `POST /api/v1/orders/{id}/mock-payment`（带 CSRF Token）返回 `200 OK` 且 `status = "PAID"`。
- [ ] 重复请求同一已支付订单返回 `200 OK`。
- [ ] 请求他人订单或不存在的订单返回 `404`。
- [ ] 请求已取消订单或已到期订单返回 `409`，且已到期订单在数据库中确实变更为 `EXPIRED`、座位已释放。
- [ ] 未登录返回 `401`，缺少 CSRF Token 返回 `403`。

---

### [TASK-03] 实现到期候选扫描与逐单短事务（定时关单）

- **估算**：1.5 天
- **前置依赖**：TASK-01
- **任务目标**：实现后台定时扫描任务，每隔 10 秒按 `(status, expire_time, id)` 索引分批捞取已过期的 `PENDING_PAYMENT` 订单，并逐笔在独立短事务中关闭订单、释放座位和额度。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `src/main/java/com/example/ticketcloud/booking/mapper/TicketOrderMapper.java` & `TicketOrderService.java`
   - 新增按游标查询到期候选订单 ID（或摘要）的方法（利用 `idx_order_status_expire (status, expire_time, id)`）：
     ```sql
     SELECT id, user_id AS userId, session_id AS sessionId, status, seat_count AS seatCount, expire_time AS expireTime
     FROM ticket_order
     WHERE status = 'PENDING_PAYMENT'
       AND expire_time <= #{now}
       AND (expire_time > #{lastExpireTime} OR (expire_time = #{lastExpireTime} AND id > #{lastId}))
     ORDER BY expire_time ASC, id ASC
     LIMIT #{limit}
     ```
     （首轮扫描可传无游标版本 `WHERE status = 'PENDING_PAYMENT' AND expire_time <= #{now} ORDER BY expire_time ASC, id ASC LIMIT #{limit}`）。
   - 新增内部按主键加锁查询方法：`findByIdForUpdate(@Param("id") Long id)`（供后台任务在不知道 `userId` 时锁定订单）。
2. **[新建类]** `src/main/java/com/example/ticketcloud/application/OrderExpiryService.java`
   - 提供单笔过期处理短事务方法：`@Transactional public boolean expireSingleOrder(Long orderId)`
   - **分步实现流程**：
     1. 先无锁点查 `TicketOrder` 获取 `userId` 和 `sessionId`（若不存在或已非 `PENDING_PAYMENT` 直接返回 `false`）；
     2. 按固定顺序加锁：① `ticketUserQuotaService.lockQuota(order.getUserId(), order.getSessionId())` → ② `order = ticketOrderService.findByIdForUpdate(orderId)`；
     3. 再次校验状态：若 `!"PENDING_PAYMENT".equals(order.getStatus())`，返回 `false`（已被用户刚好支付或取消）；
     4. 取数据库时间 `LocalDateTime now = databaseTimeService.currentUtcTime()`；若 `now.isBefore(order.getExpireTime())`（未到期），返回 `false`；
     5. 调用 `orderClosingService.closePendingOrderInTransaction(order, "EXPIRED", now)`，返回 `true`。
3. **[新建类]** `src/main/java/com/example/ticketcloud/application/OrderExpiryJob.java`
   - 使用 `@Scheduled(fixedDelayString = "${ticket.order.expiry.scan-interval-ms:10000}")` 定期执行；
   - **候选查询与逐笔事务分离**：先在无事务状态下调用 Mapper 捞出一批（默认 `batchSize = 100`）到期订单，再 `for` 循环调用 `orderExpiryService.expireSingleOrder(candidate.getId())`；
   - 单笔 catch `Exception` 记录参数化错误日志后继续处理下一笔，防止单笔异常毒化整批任务；设置单轮时间预算（如 5 秒），超时留待下一轮继续。
4. **[修改已有]** `src/main/java/com/example/ticketcloud/TicketCloudApplication.java` & `src/main/resources/application.properties`
   - 开启定时任务（或通过配置开关 `ticket.order.expiry.enabled=true` 控制 `@ConditionalOnProperty`），配置 `ticket.order.expiry.batch-size=100`。
5. **[新建测试]** `src/test/java/com/example/ticketcloud/application/OrderExpiryServiceIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 未到期订单（`now < expire_time`）即使被传入 `expireSingleOrder()` 也不会被释放。
- [ ] 已到期订单被扫描后：订单变为 `EXPIRED`、座位释放为 `AVAILABLE`、用户额度 `held_count` 扣减。
- [ ] 批次中某笔订单人为制造数据异常（如座位数不一致触发回滚）时，仅该笔订单回滚，同批次后续正常到期订单仍能成功关闭。
- [ ] 订单过期释放后，该座位被新订单重新占用（`HELD`），此时旧订单再次重复执行 `expireSingleOrder()` 会安全跳过，绝不影响新订单的座位占用。

---

### [TASK-04] 验证交易并发与回滚（真实 MySQL 并发集成测试）

- **估算**：1.5 天
- **前置依赖**：TASK-01, TASK-02, TASK-03
- **任务目标**：编写多线程真实 MySQL 并发集成测试，压测验证“同座并发抢购”、“同一订单并发支付+取消+超时关单竞争”、“数据不变量破坏时的三表原子回滚”。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建测试]** `src/test/java/com/example/ticketcloud/application/OrderConcurrencyIT.java`
   - **测试场景 1（同座并发抢购防超卖）**：使用 `ExecutorService` + `CountDownLatch`，让 20 个不同用户同时抢购同一场次的同一个座位（或有重叠的座位组合）。断言：最终只有 1 个订单成功创建（`PENDING_PAYMENT`），其余 19 个收到 `BusinessConflictException`，座位 `current_order_id` 指向唯一成功订单，无死锁、无超卖。
   - **测试场景 2（同用户首次下单并发初始化额度）**：同一用户使用 2 个不同 `Idempotency-Key` 并发购买同一场次的不同座位（总票数不超限购）。断言：两次均不会因为 `ticket_user_quota` 初始化触发死锁或 500，额度 `held_count` 准确累加。
   - **测试场景 3（支付、取消、超时关单三方并发竞争）**：对同一笔待支付订单，3 个线程同时发起 `pay()`、`cancel()`、`expireSingleOrder()`。断言：最终只产生唯一终态（要么 `PAID` 且座位 `SOLD`、`paid_count` 增加；要么 `CANCELLED/EXPIRED` 且座位 `AVAILABLE`、`held_count=0`），绝不出现“订单 PAID 但座位被释放”的中间脏状态。
2. **[新建测试]** `src/test/java/com/example/ticketcloud/application/OrderRollbackIT.java`
   - **测试场景（三表原子回滚）**：人为在测试中篡改待支付订单的关联座位状态或额度 `held_count` 制造行数不匹配，触发 `pay()` 或 `cancel()` 抛出 `IllegalStateException`。用独立连接查询数据库，断言 `ticket_order`、`ticket_session_seat`、`ticket_user_quota` 三张表全部回滚到调用前状态。

#### ✅ 验收标准 Checklist（DoD）
- [ ] `OrderConcurrencyIT` 和 `OrderRollbackIT` 在真实 MySQL 上连续运行 5 次全部绿灯通过。
- [ ] 并发测试结束后执行 [02_DATA_DESIGN.md §5](02_DATA_DESIGN.md) 的对账 SQL，无任何孤儿座位或额度不一致记录。

---

### [TASK-05] 统一 REST 错误信封与 Spring Security 异常响应

- **估算**：1.5 天
- **前置依赖**：仓库基线
- **任务目标**：实现全局异常处理器 `@RestControllerAdvice` 和统一的 JSON 错误响应结构 `{"error":{"code":"...","message":"..."},"requestId":"..."}`，将所有业务冲突、参数校验、401/403 鉴权失败统一到 [03_API_SPEC.md §1](03_API_SPEC.md) 的规范格式。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]** `src/main/java/com/example/ticketcloud/common/exception/ErrorCode.java`
   - 定义枚举，包含 `HttpStatus status` 与 `String code`，覆盖 `03_API_SPEC.md` 中的所有错误码：
     - `400`: `INVALID_ARGUMENT`, `DUPLICATE_SEAT_POSITION`
     - `401`: `AUTH_REQUIRED`, `BAD_CREDENTIALS`
     - `403`: `ADMIN_REQUIRED`, `CSRF_INVALID`
     - `404`: `SHOW_NOT_FOUND`, `SESSION_NOT_FOUND`, `ORDER_NOT_FOUND`, `WAITLIST_NOT_FOUND`
     - `409`: `USERNAME_TAKEN`, `IDEMPOTENCY_CONFLICT`, `SALE_UNAVAILABLE`, `SEAT_UNAVAILABLE`, `QUOTA_EXCEEDED`, `ORDER_EXPIRED`, `STATE_CONFLICT`, `LAYOUT_CONFLICT`, `WAITLIST_ALREADY_ACTIVE`
     - `429`: `RATE_LIMITED`
     - `500`: `INTERNAL_ERROR`
     - `503`: `TEMPORARILY_UNAVAILABLE`, `CACHE_UNAVAILABLE`
2. **[修改已有]** `src/main/java/com/example/ticketcloud/common/exception/BusinessConflictException.java`（及可选新增 `ResourceNotFoundException.java`）
   - 增加 `private final ErrorCode errorCode;` 字段与构造函数 `BusinessConflictException(ErrorCode errorCode, String message)`（保留旧单参构造函数默认映射 `ErrorCode.STATE_CONFLICT` 以兼容过渡）；
   - 更新现有 Service（`ManualOrderCreationService`、`OrderPlacementService`、`OrderPaymentService`、`OrderCancellationService`、`RegistrationService` 等）抛出的 `BusinessConflictException`，传入精确的 `ErrorCode`（如选座已被占传 `ErrorCode.SEAT_UNAVAILABLE`，超限购传 `ErrorCode.QUOTA_EXCEEDED`，幂等异参传 `ErrorCode.IDEMPOTENCY_CONFLICT`）。
3. **[新建类]** `src/main/java/com/example/ticketcloud/web/dto/ApiErrorResponse.java`
   - 结构：`public record ApiErrorResponse(ErrorDetail error, String requestId) { public record ErrorDetail(String code, String message) {} }`
4. **[新建类]** `src/main/java/com/example/ticketcloud/web/ApiExceptionHandler.java`
   - `@RestControllerAdvice` 统一拦截：
     - `BusinessConflictException` → 对应 `errorCode.status()`（409）与 `errorCode.code()`
     - `MethodArgumentNotValidException` / `IllegalArgumentException` / `MethodArgumentTypeMismatchException` / `MissingRequestHeaderException` → `400 INVALID_ARGUMENT`
     - `ResponseStatusException` → 提取状态码与错误码
     - `Exception`（兜底未知异常）→ 记录含 `requestId` 的 ERROR 日志（脱敏，绝不向客户端输出 SQL 或堆栈），返回 `500 INTERNAL_ERROR`（`"系统内部错误"`）。
5. **[修改已有]** `src/main/java/com/example/ticketcloud/identity/config/SecurityConfig.java` & 各 Controller
   - 在 `SecurityConfig` 中配置 `authenticationEntryPoint`（返回 `401 AUTH_REQUIRED` JSON）、登录 `failureHandler`（返回 `401 BAD_CREDENTIALS` JSON）、`accessDeniedHandler`（区分 `CsrfException` 返回 `403 CSRF_INVALID` JSON，其余权限不足返回 `403 ADMIN_REQUIRED` JSON）；
   - 清理各 Controller 中手写的 `try { ... } catch (BusinessConflictException e) { throw new ResponseStatusException(...); }` 样板代码，交由 `ApiExceptionHandler` 统一处理。
6. **[新建测试]** `src/test/java/com/example/ticketcloud/web/ApiErrorHttpIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 参数校验失败（400）、未登录（401）、账密错误（401）、普通用户访问 `/api/v1/admin/**`（403 `ADMIN_REQUIRED`）、缺 CSRF Token（403 `CSRF_INVALID`）、资源不存在（404）、各类业务冲突（409）均返回 `{"error":{"code":"...","message":"..."},"requestId":"..."}`。
- [ ] 500 错误响应体不包含任何类名、SQL 语句或堆栈信息。

---

### [TASK-06] 补齐公开演出目录列表与可见性规则（API-06, API-07）

- **估算**：1 天
- **前置依赖**：TASK-05
- **任务目标**：实现 `GET /api/v1/shows` 分页列表，并统一 `GET /api/v1/shows/{id}` 的公开可见性规则（仅当演出下至少存在一个 `PUBLISHED` 或 `STOPPED` 场次时才对公众可见，纯草稿演出不对外暴露）。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]** `src/main/java/com/example/ticketcloud/web/dto/PageResponse.java`
   - 通用分页响应包装类：`public record PageResponse<T>(List<T> items, int page, int size, long total) {}`（供演出列表、订单列表、候补列表共用）。
2. **[修改已有]** `src/main/java/com/example/ticketcloud/catalog/mapper/TicketShowMapper.java` & `TicketShowService.java`
   - 新增公开演出查询条件（使用 `EXISTS (SELECT 1 FROM ticket_session s WHERE s.show_id = ticket_show.id AND s.status IN ('PUBLISHED', 'STOPPED'))`）：
     - `findPublicById(@Param("id") Long id)`
     - `countPublicShows()`
     - `findPublicShows(@Param("offset") int offset, @Param("limit") int limit)`（按 `id DESC` 排序）。
3. **[修改已有]** `src/main/java/com/example/ticketcloud/web/TicketShowController.java` & `SecurityConfig.java`
   - 在 `SecurityConfig` 中放行 `HttpMethod.GET, "/api/v1/shows"` 为 `permitAll()`；
   - 实现 `GET /api/v1/shows`（校验 `page >= 1`、`1 <= size <= 100`，默认 `page=1, size=20`）；
   - 将 `GET /api/v1/shows/{id}` 改为只返回公开可见演出（或是保持 `API-08 GET /api/v1/shows/{id}/sessions` 对无公开场次返回空数组语义，与 `03_API_SPEC.md` 一致）。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/web/CatalogHttpIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 新建但没有任何 `PUBLISHED` / `STOPPED` 场次的演出，不会出现在 `GET /api/v1/shows` 列表中，匿名访问 `GET /api/v1/shows/{id}` 返回 `404 SHOW_NOT_FOUND`。
- [ ] 场次一旦发布为 `PUBLISHED`（或之后转为 `STOPPED`），演出即出现在公开列表与详情中。
- [ ] 分页参数 `page=0` 或 `size=101` 返回 `400 INVALID_ARGUMENT`。

---

### [TASK-07] 迁移正式管理端演出与场次创建/编辑接口（API-15 ~ API-17）

- **估算**：1.5 天
- **前置依赖**：TASK-05
- **任务目标**：提供 `/api/v1/admin/shows` 下的正式管理端接口（创建演出 `API-15`、部分更新演出 `API-16`、创建场次 `API-17`），替代原有的 `/api/dev/**` 临时接口。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]** `src/main/java/com/example/ticketcloud/web/dto/UpdateTicketShowRequest.java`
   - 支持 `PATCH` 部分更新：`title`、`description`、`posterUrl`（可结合 `JsonNullable` 或通过 `Map` / 显式字段存在性校验实现“至少提供一个字段，必填字段 `title` 若提供则不可为空且 `<= 200` 字符”）。
2. **[修改已有]** `src/main/java/com/example/ticketcloud/catalog/mapper/TicketShowMapper.java` & `TicketShowService.java`
   - 新增 `@Transactional` 的演出更新方法 `updateShow(Long id, ...)`（先 `findByIdForUpdate` 锁定或点查合并字段，再执行 `UPDATE`）。
3. **[新建类]** `src/main/java/com/example/ticketcloud/web/AdminShowController.java`
   - 实现 `POST /api/v1/admin/shows`（API-15，返回 201）；
   - 实现 `PATCH /api/v1/admin/shows/{id}`（API-16，返回 200，不存在返回 `404 SHOW_NOT_FOUND`）；
   - 实现 `POST /api/v1/admin/shows/{id}/sessions`（API-17，复用 `TicketSessionService.create`，校验 `saleStartTime < saleEndTime <= startTime` 及 `maxBuyLimit > 0`，返回 201）。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/web/AdminShowHttpIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] `ADMIN` 角色可成功创建演出、PATCH 修改演出标题/描述/海报、在演出下创建 `DRAFT` 场次。
- [ ] `PATCH /api/v1/admin/shows/{id}` 传空 JSON `{}` 或将 `title` 设为 `""` / 超 200 字符时返回 `400 INVALID_ARGUMENT`。
- [ ] 普通 `USER` 访问上述接口返回 `403 ADMIN_REQUIRED`。

---

### [TASK-08] 实现草稿场次编辑与正式座位批量初始化接口（API-18 ~ API-21）

- **估算**：1.5 天
- **前置依赖**：TASK-07
- **任务目标**：实现管理端修改 `DRAFT` 草稿场次（`API-18`）和正式座位布局初始化（`API-19`），将座位初始化升级为 **`zoneCode` 大写归一化 + MyBatis 分批批量插入**（支撑万座快速建库），并在场次行锁下串行化“编辑/初始化/发布”。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]** `src/main/java/com/example/ticketcloud/web/dto/UpdateTicketSessionRequest.java`
   - 支持 `PATCH /api/v1/admin/sessions/{id}` 部分更新：`venueName`、`startTime`、`saleStartTime`、`saleEndTime`、`maxBuyLimit`。
2. **[修改已有]** `src/main/java/com/example/ticketcloud/catalog/mapper/TicketSessionMapper.java` & `TicketSessionService.java`
   - 新增 `@Transactional` 方法 `updateDraftSession(Long sessionId, ...)`：
     1. 调用 `findByIdForUpdate(sessionId)` 锁定场次（不存在返回 `404 SESSION_NOT_FOUND`）；
     2. 校验状态必须为 `"DRAFT"`，否则抛 `BusinessConflictException(ErrorCode.STATE_CONFLICT, "仅草稿场次允许修改")`；
     3. 合并非空字段后复核 `saleStartTime < saleEndTime <= startTime` 及 `maxBuyLimit > 0`，执行 `UPDATE`。
3. **[修改已有]** `src/main/java/com/example/ticketcloud/inventory/mapper/TicketSessionSeatMapper.java` & `TicketSessionSeatService.java` & `SeatInitializationService.java`
   - 在 `TicketSessionSeatMapper` 中新增批量插入方法 `insertBatch(@Param("seats") List<TicketSessionSeat> seats)`（使用 `<script>INSERT INTO ticket_session_seat (...) VALUES <foreach ...>`）；
   - 在 `TicketSessionSeatService.initialize(Long sessionId, List<TicketSessionSeat> seats)` 中：
     - 将每个座位的 `zoneCode` 统一执行 `seat.getZoneCode().trim().toUpperCase(Locale.ROOT)`；
     - 按每批 500~1000 条分批调用 `insertBatch`，替代原先缓慢的逐条 `insert`；
     - 捕获唯一键冲突（重复的 `(zone_code, row_no, segment_no, position_no)` 或 `seat_label`）转化为 `BusinessConflictException(ErrorCode.LAYOUT_CONFLICT, "座位坐标或座号冲突")`。
4. **[修改已有]** `src/main/java/com/example/ticketcloud/web/TicketSessionController.java`
   - 挂载正式管理端路由：`PATCH /api/v1/admin/sessions/{id}`（API-18）和 `POST /api/v1/admin/sessions/{id}/seats`（API-19），并回归验证已有的 `publish`（API-20）和 `stop-sale`（API-21）。
5. **[新建测试]** `src/test/java/com/example/ticketcloud/web/AdminSessionHttpIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] `DRAFT` 场次可部分修改时间和场馆；一旦 `publish` 为 `PUBLISHED`，再调用 `PATCH` 或初始化座位均返回 `409 STATE_CONFLICT`。
- [ ] 批量初始化座位中若存在重复坐标/座号，整批事务回滚（数据库中该场次座位数仍为 0）并返回 `409 LAYOUT_CONFLICT`。
- [ ] 传入小写 `"a"` 区，落库后 `zone_code` 自动归一为 `"A"`。

---

### [TASK-09] 补齐本人订单分页与管理员订单分页查询（API-12, API-22）

- **估算**：1.5 天
- **前置依赖**：TASK-01, TASK-05
- **任务目标**：实现用户查询本人订单列表 `GET /api/v1/orders`（API-12）和管理员按场次/状态筛选订单列表 `GET /api/v1/admin/orders`（API-22）。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]** `src/main/java/com/example/ticketcloud/web/dto/AdminTicketOrderResponse.java`（或在 `TicketOrderResponse` 中扩展可选 `userId` 字段，按 `03_API_SPEC.md` API-22 包含 `"userId": "7"`）。
2. **[修改已有]** `src/main/java/com/example/ticketcloud/booking/mapper/TicketOrderMapper.java` & `TicketOrderService.java`
   - 新增本人订单分页计数与查询（命中 `idx_order_user_created (user_id, created_at, id)`，按 `created_at DESC, id DESC` 排序）：
     - `long countByUserId(@Param("userId") Long userId)`
     - `List<TicketOrder> findPageByUserId(@Param("userId") Long userId, @Param("offset") int offset, @Param("limit") int limit)`
   - 新增管理端动态条件分页计数与查询（可选过滤 `sessionId` 和 `status`，命中 `008` 索引 `idx_order_session_status_created`，按 `created_at DESC, id DESC` 排序）：
     - `long countForAdmin(@Param("sessionId") Long sessionId, @Param("status") String status)`
     - `List<TicketOrder> findPageForAdmin(@Param("sessionId") Long sessionId, @Param("status") String status, @Param("offset") int offset, @Param("limit") int limit)`
3. **[修改已有]** `src/main/java/com/example/ticketcloud/web/TicketOrderController.java`
   - 实现 `GET /api/v1/orders`（API-12，返回 `PageResponse<TicketOrderResponse>`）；
   - 实现 `GET /api/v1/admin/orders`（API-22，校验 `status` 若传入则必须属于 4 种合法订单状态枚举，否则返回 `400 INVALID_ARGUMENT`）。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/web/OrderListHttpIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 用户 A 只能查到自己的订单列表，绝不会出现用户 B 的订单；`created_at` 相同时按 `id DESC` 稳定排序不重不漏。
- [ ] 管理员可按 `sessionId`、`status` 或两者组合筛选订单，返回结果包含 `userId` 且 `total` 与列表一致。

---

### [TASK-10] 交付用户端页面与交易交互闭环

- **估算**：2 天
- **前置依赖**：TASK-02, TASK-06, TASK-09
- **任务目标**：在 `src/main/resources/static/` 下实现用户端单页应用（注册、登录、浏览演出与场次、可视化选座、带 UUID 幂等键下单、倒计时与模拟支付/取消、本人订单列表）。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `src/main/java/com/example/ticketcloud/identity/config/SecurityConfig.java`
   - 放行静态资源路由：`requestMatchers(HttpMethod.GET, "/", "/index.html", "/admin.html", "/*.js", "/*.css", "/favicon.ico").permitAll()`。
2. **[新建前端文件]**
   - `src/main/resources/static/index.html`
   - `src/main/resources/static/app.js`
   - `src/main/resources/static/app.css`
   - **核心交互要求（按 [04_DETAILED_DESIGN.md §4.4](04_DETAILED_DESIGN.md)）**：
     - 封装统一 `apiFetch(url, options)`：自动携带会话 Cookie 与 `X-CSRF-TOKEN` 请求头；登录或退出成功后自动重新调用 `GET /api/v1/auth/csrf` 刷新令牌；
     - **幂等键管理**：用户选定座位后生成一个 UUID 作为当前购买意图的 `Idempotency-Key`；网络超时或点击重试时复用该 UUID，只有用户改变了所选座位或场次时才重新生成新 UUID；
     - 下单返回 `409 SEAT_UNAVAILABLE` 时提示用户并自动刷新当前场次座位图；
     - 订单详情展示基于服务端 `expireTime` 的倒计时，支持一键“模拟支付”与“取消订单”。

#### ✅ 验收标准 Checklist（DoD）
- [ ] 浏览器打开 `http://localhost:8080/` 可完整走通：注册 → 登录 → 选演出 → 选场次 → 选座下单 → 模拟支付/取消 → 查看我的订单列表。
- [ ] 登录后 CSRF Token 自动刷新，不会出现第一次写操作报 `403 CSRF_INVALID`。

---

### [TASK-11] 交付管理端页面与生产环境 `/api/dev/**` 路由关闭开关

- **估算**：1.5 天
- **前置依赖**：TASK-07, TASK-08, TASK-09
- **任务目标**：交付管理员后台页面 `admin.html`（创建/编辑演出、创建/编辑草稿场次、批量导入/生成座位布局、一键发布/停售、查询全部订单），并通过配置开关在生产 profile 下彻底禁用 `/api/dev/**` 调试接口。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建前端文件]**
   - `src/main/resources/static/admin.html`
   - `src/main/resources/static/admin.js`
2. **[修改已有]** 开发调试路由开关控制
   - 将 `/api/dev/**` 端点抽取或通过 `@ConditionalOnProperty(name = "ticket.dev-endpoints.enabled", havingValue = "true", matchIfMissing = true)`（或在过滤器/Controller 中检查配置）控制；
   - 新建 `src/main/resources/application-prod.properties`，设置 `ticket.dev-endpoints.enabled=false`、`server.servlet.session.cookie.http-only=true`、`server.servlet.session.cookie.secure=true`、`server.servlet.session.cookie.same-site=lax`。

#### ✅ 验收标准 Checklist（DoD）
- [ ] 管理员登录 `http://localhost:8080/admin.html` 可完成：新建演出 → 新建草稿场次 → 初始化座位 → 发布场次 → 停售场次 → 按状态筛选订单。
- [ ] 以 `--spring.profiles.active=prod` 启动时，访问任何 `/api/dev/**` 接口均返回 `404`。

---

### [TASK-12] 建设 M1 容器化部署与备份恢复运行手册

- **估算**：2 天
- **前置依赖**：TASK-04, TASK-10, TASK-11
- **任务目标**：提供 Docker Compose 一键部署环境（Nginx HTTPS 反向代理 + Spring Boot 应用 + MySQL 8.4）与运维恢复演练手册，完成 M1 里程碑发布关口验收。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建部署文件]**
   - `deploy/Dockerfile`（基于 Java 21 构建与运行镜像）
   - `deploy/compose.yml`（编排 `nginx`、`app`、`mysql:8.4`，挂载 `sql/001~008` 初始化脚本与健康检查）
   - `deploy/nginx.conf`（反向代理 `/api/` 与静态页面）
   - `deploy/env.example`（环境变量模板：`TICKET_DB_URL`、`TICKET_DB_USERNAME`、`TICKET_DB_PASSWORD`）
2. **[新建文档]** `docs/OPERATIONS.md`
   - 记录启动命令、数据库迁移步骤、备份与恢复命令、数据对账 SQL（引用 `02_DATA_DESIGN.md §5`）以及应用回退步骤。

#### ✅ 验收标准 Checklist（DoD）
- [ ] 空环境下通过 Docker Compose 启动后，数据库 `001~008` 自动建表建索引，应用健康启动。
- [ ] 走通管理员发布演出 → 普通用户下单 → 支付 → 过期扫描释放全链路冒烟测试。

---

## M2 · 自动连座、高并发缓存、Lua 预扣与限流熔断（TASK-13 ~ TASK-17）

### [TASK-13] 实现自动连座滑动窗口选择器（纯算法与查询）

- **估算**：1 天
- **前置依赖**：TASK-04
- **任务目标**：实现按“同区、同排、同段（`segment_no`）、位置号（`position_no`）连续递增”规则寻找 $N$（$1 \sim 4$）个连续可售座位的算法。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `src/main/java/com/example/ticketcloud/inventory/mapper/TicketSessionSeatMapper.java` & `TicketSessionSeatService.java`
   - 新增按场次和区域查询座位并按物理位置排序的方法（供连座算法扫描）：
     ```sql
     SELECT id, session_id AS sessionId, zone_code AS zoneCode, zone_name AS zoneName,
            row_no AS rowNo, seat_label AS seatLabel, segment_no AS segmentNo,
            position_no AS positionNo, seat_offset AS seatOffset, price, status
     FROM ticket_session_seat
     WHERE session_id = #{sessionId} AND zone_code = #{zoneCode}
     ORDER BY row_no ASC, segment_no ASC, position_no ASC, id ASC
     ```
   - 新增验证场次内某个 `zoneCode` 是否存在的方法：`boolean existsZoneInSession(Long sessionId, String zoneCode)`。
2. **[新建类]** `src/main/java/com/example/ticketcloud/inventory/service/ContiguousSeatSelector.java`
   - 提供纯函数方法：`public List<TicketSessionSeat> select(List<TicketSessionSeat> zoneSeats, int needCount)`
   - **算法规则（按 [04_DETAILED_DESIGN.md §4.5](04_DETAILED_DESIGN.md)）**：
     - 维护一个滑动窗口 `List<TicketSessionSeat> window`；
     - 遍历已按 `(row_no, segment_no, position_no, id)` 排好序的 `zoneSeats`：
       1. 若当前座位 `!"AVAILABLE".equals(seat.getStatus())`：清空 `window.clear()`，继续下一个；
       2. 若 `window` 非空，检查当前座位与 `window` 最后一个座位 `prev` 是否连续：必须满足 `seat.getRowNo().equals(prev.getRowNo())` 且 `seat.getSegmentNo().equals(prev.getSegmentNo())` 且 `seat.getPositionNo() == prev.getPositionNo() + 1`；若不满足（跨排、跨过道分段、中间断号），清空 `window.clear()`；
       3. 将当前座位加入 `window`；
       4. 若 `window.size() == needCount`：立即返回 `List.copyOf(window)`（取首个满足的连续窗口）；
     - 遍历结束仍未凑够 `needCount`：返回空列表 `List.of()`。
3. **[新建测试]** `src/test/java/com/example/ticketcloud/inventory/ContiguousSeatSelectorTest.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 单元测试覆盖：正常同排同段连座、跨排中断、跨过道（`segment_no` 变化）中断、`position_no` 跳号中断、中间夹杂 `HELD`/`SOLD` 座位中断、`needCount=1~4` 边界。

---

### [TASK-14] 接入自动连座下单与共用建单事务（API-10 扩展）

- **估算**：2 天
- **前置依赖**：TASK-13
- **任务目标**：扩展 `POST /api/v1/orders` 支持 `seatIds`（手动选座）与 `autoSelect: {zoneCode, count}`（自动连座）二选一，并将建单事务抽为手选、自动、后续 M3 候补撮合三者共用的 `OrderCreationService`。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `src/main/java/com/example/ticketcloud/web/dto/CreateOrderRequest.java`
   - `seatIds` 改为非 `@NotEmpty`（条件必填），新增嵌套对象 `AutoSelectRequest autoSelect`（含 `String zoneCode`, `Integer count`）。
2. **[修改已有]** `src/main/java/com/example/ticketcloud/application/OrderRequestNormalizer.java`
   - 校验 `seatIds` 与 `autoSelect` **必须且只能提供一种**（否则抛 `IllegalArgumentException` → 400）；
   - 新增 `normalizeZoneCode(String zoneCode)`：非空、长度 $\le 32$，统一返回 `zoneCode.trim().toUpperCase(Locale.ROOT)`；
   - 新增 `normalizeAutoCount(Integer count)`：校验 $1 \le count \le 4$；
   - 新增自动选座幂等摘要：`createAutoRequestHash(Long sessionId, String normalizedZoneCode, int count)`，固定格式 `"mode=AUTO&sessionId=" + sessionId + "&zoneCode=" + normalizedZoneCode + "&count=" + count` 的 SHA-256。
3. **[新建/重构类]** `src/main/java/com/example/ticketcloud/application/OrderCreationService.java`（整合原 `ManualOrderCreationService`）
   - 统一事务内锁序与建单逻辑（按 [04_DETAILED_DESIGN.md §4.1 & §4.5](04_DETAILED_DESIGN.md)）：
     1. 校验场次存在、状态为 `PUBLISHED`、当前数据库时间 `now` 在售卖窗口内；
     2. 准备并锁定用户场次额度（`ticketUserQuotaService.ensureAndLockQuota`），锁查幂等订单 `findByUserIdAndIdempotencyKeyForUpdate`（若已存在则校验 `requestHash` 后直接返回原订单）；
     3. 校验并占用用户额度 `holdQuota`；
     4. 获取目标座位并按座位主键 ID 升序执行 `findByIdForUpdate` 锁定与复核状态 `AVAILABLE`（自动连座模式先查询该区座位调用 `ContiguousSeatSelector.select(...)` 找到窗口，若为空抛 `BusinessConflictException(ErrorCode.SEAT_UNAVAILABLE, "所选区域无足够连续座位")`，再按座位 ID 升序加锁复核）；
     5. 插入 `ticket_order` 与 `ticket_order_item`，更新座位为 `HELD`。
4. **[修改已有]** `OrderPlacementService.java` & `TicketOrderController.java`
   - 支持分发手动选座与自动连座请求。
5. **[新建测试]** `src/test/java/com/example/ticketcloud/application/AutoOrderIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 同时传 `seatIds` 和 `autoSelect`、或两者都不传，返回 `400 INVALID_ARGUMENT`。
- [ ] 自动选座传入 `"a"` 区与 `"A"` 区使用同一幂等键重试可命中同一订单（200）；改成 `"B"` 区或不同 `count` 使用同一幂等键返回 `409 IDEMPOTENCY_CONFLICT`。
- [ ] 多线程并发自动连座 + 手动选座争抢同一区域座位时，无重复分座、无超卖、无死锁。

---

### [TASK-15] 实现紧凑座位图（BitMap 位图编码）与预热契约（API-09, API-23）

- **估算**：1.5 天
- **前置依赖**：TASK-08
- **任务目标**：扩展 `GET /api/v1/sessions/{id}/seats?format=compact` 支持紧凑格式（静态布局 + Base64 可售状态位图，1 bit 表示 1 个座位），并定义管理员预热接口 `POST /api/v1/admin/sessions/{id}/preheat`（API-23）。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]** `src/main/java/com/example/ticketcloud/web/dto/CompactSeatMapResponse.java`
   - 按 [03_API_SPEC.md API-09](03_API_SPEC.md) 定义字段：`int layoutVersion`（固定 1）、`int seatCount`、`Instant asOf`、`String availability`（Base64 字符串）、`List<SeatLayoutItem> layout`（含 `id, zoneCode, zoneName, rowNo, segmentNo, positionNo, seatOffset, seatLabel, price`）。
2. **[新建类]** `src/main/java/com/example/ticketcloud/application/SeatMapService.java`
   - 实现位图编码器（按 [02_DATA_DESIGN.md §4](02_DATA_DESIGN.md)）：
     - 校验场次座位 `seat_offset` 从 `0` 到 `seatCount - 1` 严格连续（若不连续或稀疏，降级或拒绝紧凑格式）；
     - `byte[] bitmap = new byte[(seatCount + 7) / 8]`;
     - 当 `seatOffset` 对应的座位状态为 `"AVAILABLE"` 时：`bitmap[seatOffset / 8] |= (byte) (1 << (seatOffset % 8))`（低位优先 LSB-first，offset 0 对应首字节 `0x01`）；
     - `Base64.getEncoder().encodeToString(bitmap)`。
3. **[修改已有]** `src/main/java/com/example/ticketcloud/web/TicketSessionController.java`
   - `GET /api/v1/sessions/{id}/seats` 增加 `@RequestParam(name = "format", defaultValue = "json") String format`：
     - `format=json`：保持返回原有 `List<TicketSessionSeatResponse>` 数组；
     - `format=compact`：返回 `CompactSeatMapResponse`；
     - 其他非法 `format` 值返回 `400 INVALID_ARGUMENT`。
   - 新增 `POST /api/v1/admin/sessions/{id}/preheat`（API-23，仅允许 `PUBLISHED` 或 `STOPPED` 场次预热，草稿场次返回 `409 STATE_CONFLICT`）。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/application/SeatMapServiceTest.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 单座可售时 `availability` 为 `"AQ=="`（即 `0x01`）；8 个座位全可售为 `"/w=="`（`0xFF`）；第 0 和第 2 座可售为 `"BQ=="`（`0x05`）。
- [ ] `format=json` 与 `format=compact` 解码后的每个 `seatOffset` 可售状态 100% 一致。

---

### [TASK-16] 接入 Redis / Redisson 座位图缓存、事务提交后失效与受控回源

- **估算**：2 天
- **前置依赖**：TASK-15, TASK-14
- **任务目标**：引入 Spring Data Redis 与 Redisson，缓存静态布局（TTL 24h）与动态可售位图（TTL 3s），在库存变更事务 `afterCommit` 阶段自动失效动态位图，并使用 Redisson 分布式信号量/锁（兼容单机降级信号量）限制并发回源保护 MySQL。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `pom.xml` & `src/main/resources/application.properties`
   - 引入 `spring-boot-starter-data-redis`、`redisson` 客户端与 Jackson 序列化支持；配置 Redis 连接与超时参数。
2. **[新建类]** `src/main/java/com/example/ticketcloud/inventory/cache/RedisSeatMapCache.java`
   - 维护两个 Redis Key（按 [02_DATA_DESIGN.md §4](02_DATA_DESIGN.md)）：
     - `ticket:v1:session:{id}:layout:1`（JSON 静态布局，TTL 24 小时）
     - `ticket:v1:session:{id}:availability:1`（含 `version, seatCount, asOf, availability` Base64 位图，TTL 3 秒）
   - 提供 `evictAvailabilityAfterCommit(Long sessionId)` 方法：
     - 使用 `TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() { @Override public void afterCommit() { ... } })` 在事务真正提交后删除 `availability` Key；删除失败仅打 WARN 日志，依靠 3 秒 TTL 自动收敛。
3. **[修改已有]** `SeatMapService.java`、`OrderCreationService.java`、`OrderClosingService.java`、`OrderPaymentService.java`
   - 在 `SeatMapService` 中加入缓存读取、版本与 seatCount 校验，以及基于 Redisson 分布式信号量/单飞锁（Redis 故障时自动降级为进程内 `ConcurrentHashMap<Long, Semaphore>` + 全局 `Semaphore`）的有界回源，等待超时抛 `503 TEMPORARILY_UNAVAILABLE`；
   - 在建单、关单、支付事务结束前注册 `redisSeatMapCache.evictAvailabilityAfterCommit(sessionId)`。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/application/SeatMapCacheIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 下单或取消成功后，紧接着查询 `format=compact` 能立即拿到最新座位状态（旧缓存已在 `afterCommit` 被删除）。
- [ ] 下单事务回滚时，不会错误触发 Redis 失效或污染缓存。
- [ ] 模拟 Redis 宕机或超时，查询接口能自动受控回源 MySQL（或超载时返回 `503`），且下单交易不受错误缓存影响。

---

### [TASK-16B] 接入 Sentinel 限流、熔断与降级防护

- **估算**：1.5 天
- **前置依赖**：TASK-16
- **任务目标**：在模块化单体中直接接入 Sentinel（不依赖微服务框架），对高频热点接口实施 QPS 限流保护（返回 `429 RATE_LIMITED`），并对 Redis 回源查询实施熔断降级保护（返回 `503 TEMPORARILY_UNAVAILABLE`），防止流量洪峰打垮交易数据库。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `pom.xml` & `src/main/resources/application.properties`
   - 引入 Sentinel 核心与 Web 适配依赖（`sentinel-core`、`sentinel-annotation-aspectj`、`sentinel-web-servlet` 或等效单体集成），通过配置项管理默认限流与熔断阈值。
2. **[新建类]** `src/main/java/com/example/ticketcloud/common/resilience/SentinelRuleConfig.java`
   - 集中注册资源与规则：
     - 限流规则（`FlowRule`）：保护 `GET /api/v1/sessions/{id}/seats`（座位图高频刷新）与 `POST /api/v1/orders`（下单接口 QPS 保护）；
     - 熔断降级规则（`DegradeRule`）：保护座位图回源重建资源，当慢调用比例或异常比例超阈值时进入熔断窗口，直接快速失败。
3. **[修改已有]** `ApiExceptionHandler.java` & Web 拦截器
   - 统一捕获 Sentinel 的 `FlowException` → 映射为 `429 RATE_LIMITED` 标准错误信封；
   - 统一捕获 `DegradeException` → 映射为 `503 TEMPORARILY_UNAVAILABLE` 标准错误信封。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/web/SentinelProtectionIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 超过 QPS 阈值访问座位图或下单接口，稳定返回 HTTP `429` 且错误码为 `RATE_LIMITED`（含 `requestId`）。
- [ ] 触发熔断降级时，快速返回 HTTP `503` 且错误码为 `TEMPORARILY_UNAVAILABLE`，不继续向 MySQL 发起回源请求。

---

### [TASK-16C] 接入 Redis + Lua 热门场次原子预扣与 Redisson 分布式保护

- **估算**：2 天
- **前置依赖**：TASK-14, TASK-16
- **任务目标**：针对热门秒杀场次，在 MySQL 强一致建单前增加一层 **Redis + Lua 原子预扣护城河**（一次性完成场次检查、用户限购预扣、座位/区域库存预扣），将绝大部分售罄/超限/重复抢座流量在 Redis 内存层 1ms 拦截，保护 MySQL；同时以 MySQL 事务作为最终事实源，支持落库失败自动回滚 Redis 预扣与 Redis 故障自动降级直连 MySQL。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建 Lua 脚本]**
   - `src/main/resources/lua/pre_deduct_seats.lua`（手动/指定座位原子预扣：校验位图可售 + 用户限购额度，全部满足则置位占用并递增预扣计数；任一不满足直接返回精确错误码）
   - `src/main/resources/lua/rollback_pre_deduct.lua`（MySQL 建单失败、订单取消或过期释放提交后，原子恢复 Redis 座位位图与用户预扣额度）
2. **[新建类]** `src/main/java/com/example/ticketcloud/inventory/cache/RedisInventoryPreDeductService.java`
   - 扩展 `API-23 POST /api/v1/admin/sessions/{id}/preheat`：使用 Redisson 分布式锁串行化预热，将场次座位可售状态与限购规则预热进 Redis；
   - 提供 `tryPreDeduct(...)` 与 `rollbackPreDeduct(...)`；配置开关 `ticket.inventory.pre-deduct.enabled` 控制启用，Redis 不可用时降级放行由 MySQL 锁兜底。
3. **[修改已有]** `OrderPlacementService.java`、`OrderClosingService.java`
   - 热门已预热场次下单前先执行 `tryPreDeduct`；若预扣被拒直接返回 `409 SEAT_UNAVAILABLE` / `QUOTA_EXCEEDED` 不碰 MySQL；若 MySQL 建单事务回滚，立即执行 `rollbackPreDeduct`；
   - 订单取消/超时关单事务提交后（`afterCommit`），同步恢复 Redis 预扣状态。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/application/RedisLuaPreDeductIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 50 并发抢同一座位时，Lua 脚本仅放行 1 个请求进入 MySQL，其余 49 个在 Redis 层直接返回 `409 SEAT_UNAVAILABLE`。
- [ ] MySQL 建单异常回滚或用户取消订单后，Redis 预扣座位与额度准确恢复，后续用户可正常购买。
- [ ] Redis 宕机时自动降级走 MySQL 行锁链路，交易正确性不降级、不超卖。

---

### [TASK-17] 升级前端支持紧凑位图渲染/自动选座与万座容量压测

- **估算**：2 天
- **前置依赖**：TASK-10, TASK-12, TASK-14, TASK-16, TASK-16B, TASK-16C
- **任务目标**：前端 `app.js` 接入 `format=compact` 位图解码渲染与“自动连座”下单模式；编写万座场次（10,000 座）压测脚本，对比普通 JSON 与紧凑位图 + Redis 缓存的响应体积与分位延迟（P50/P95/P99），并验证 Sentinel 限流与 Redis + Lua 预扣的真实削峰效果。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `src/main/resources/static/index.html` & `src/main/resources/static/app.js`
   - 增加“手动选座 / 自动连座（选区 + 选张数 1~4）”切换；
   - 使用 `format=compact` 拉取座位图，前端在浏览器用 `atob(availability)` 按位解码每个 `seatOffset` 的可售状态。
2. **[新建压测脚本与报告]**
   - `perf/seat-map-load.js`（k6 或 JMeter / Java 压测脚本）
   - `perf/README.md`（记录 10,000 座场次下：`format=json` 无缓存 vs `format=compact` + Redis 缓存的响应字节数、QPS、P95/P99 延迟；Sentinel 限流 429 保护表现；以及 Redis + Lua 预扣开启前后的 MySQL 写入压力对比）。

#### ✅ 验收标准 Checklist（DoD）
- [ ] 浏览器前端可通过自动连座模式成功下单，位图解码渲染与实际座位状态完全一致。
- [ ] `perf/README.md` 留存真实的 10,000 座对比数据（可直接作为简历核心量化指标）。

---

## M3 · 数据库候补撮合与可靠消息 Outbox（TASK-18 ~ TASK-25）

### [TASK-18] 迁移候补表模型并实现候补申请与取消 Service

- **估算**：2 天
- **前置依赖**：TASK-14
- **任务目标**：落地 `sql/009_create_ticket_waitlist.sql` 候补表，实现候补申请（含幂等与同用户同场同区唯一 `WAITING` 校验）和用户主动取消候补的事务逻辑。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建 SQL]** `sql/009_create_ticket_waitlist.sql`
   - 从 [02_DATA_DESIGN.md §3.2](02_DATA_DESIGN.md) 复制 `ticket_waitlist` 建表 DDL。
2. **[新建类]**
   - `src/main/java/com/example/ticketcloud/waitlist/model/TicketWaitlist.java`
   - `src/main/java/com/example/ticketcloud/waitlist/mapper/TicketWaitlistMapper.java`
   - `src/main/java/com/example/ticketcloud/waitlist/service/WaitlistService.java`
   - **实现要点（按 [04_DETAILED_DESIGN.md §4.7](04_DETAILED_DESIGN.md)）**：
     - 申请候补：`zoneCode` 归一为大写，`needCount` 限 $1 \sim 2$；计算 `requestHash`；
     - 校验场次状态为 `PUBLISHED`、当前时间早于 `saleEndTime`、该场次存在该 `zoneCode`；
     - 检查该用户在该场次该区域是否已有 `status = 'WAITING'` 的候补（有则抛 `409 WAITLIST_ALREADY_ACTIVE`）；
     - 持久化候补记录（`expire_time` 取场次 `sale_end_time`）。
     - 取消候补：锁定本人候补记录，若已是 `CANCELLED` 幂等返回；若为 `WAITING` 更新为 `CANCELLED`（`terminal_reason = 'USER_CANCELLED'`）；其他终态抛 `409 STATE_CONFLICT`。
3. **[新建测试]** `src/test/java/com/example/ticketcloud/waitlist/WaitlistServiceIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 同一 `Idempotency-Key` 相同参数重试返回原候补记录；不同参数返回 `409 IDEMPOTENCY_CONFLICT`。
- [ ] 同用户、同场次、同区域已有 `WAITING` 候补时再次申请新候补返回 `409 WAITLIST_ALREADY_ACTIVE`；取消原候补后可重新申请。

---

### [TASK-19] 交付候补 HTTP API 与前端候补交互（API-24 ~ API-26）

- **估算**：1.5 天
- **前置依赖**：TASK-18, TASK-17
- **任务目标**：暴露候补创建（`API-24`）、本人候补分页列表（`API-25`）、取消候补（`API-26`）三个 REST 接口，并在前端页面支持提交候补及跳转兑现后的待支付订单。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]**
   - `src/main/java/com/example/ticketcloud/web/dto/CreateWaitlistRequest.java`
   - `src/main/java/com/example/ticketcloud/web/dto/WaitlistResponse.java`
   - `src/main/java/com/example/ticketcloud/web/WaitlistController.java`
2. **[修改已有]** `src/main/resources/static/index.html` & `src/main/resources/static/app.js`
   - 当某区域余票不足时允许提交候补（1~2 张）；在“我的候补”列表展示状态（`WAITING` / `FULFILLED` / `CANCELLED` / `EXPIRED` / `LIMIT_REJECTED`），当状态变为 `FULFILLED` 时提供跳转到对应 `fulfilledOrderId` 进行支付的入口。
3. **[新建测试]** `src/test/java/com/example/ticketcloud/web/WaitlistHttpIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] `POST /api/v1/waitlists` 新建返回 `201`，幂等重试返回 `200`。
- [ ] `GET /api/v1/waitlists` 仅返回当前登录用户的候补记录；他人调用 `POST /api/v1/waitlists/{id}/cancel` 返回 `404 WAITLIST_NOT_FOUND`。

---

### [TASK-20] 实现单条候补撮合兑现事务

- **估算**：2 天
- **前置依赖**：TASK-18
- **任务目标**：实现 `WaitlistMatchingService`，在单个数据库事务内对一条 `WAITING` 候补尝试自动寻找连续座位并生成待支付订单（幂等键 `wait:{waitlistId}`），精确区分“已支付额度永久超限（`LIMIT_REJECTED`）”与“待支付占用暂时超限（保持 `WAITING`）”。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]** `src/main/java/com/example/ticketcloud/application/WaitlistMatchingService.java`
   - 提供单条候补撮合事务方法：`@Transactional public boolean tryMatchSingleWaitlist(Long waitlistId)`
   - **分步实现流程（按 [04_DETAILED_DESIGN.md §4.7](04_DETAILED_DESIGN.md)）**：
     1. 点查候补记录，若不存在或状态非 `WAITING` 直接返回 `false`；
     2. 校验场次状态与时间，按固定顺序加锁：准备并锁用户额度 `ticket_user_quota` → 锁候补记录 `findByIdForUpdate(waitlistId)`；
     3. 复核候补状态仍为 `WAITING` 且 `fulfilled_order_id IS NULL`；
     4. 若当前时间 `now >= waitlist.getExpireTime()` 或场次已非 `PUBLISHED`（如已 `STOPPED`）：将候补更新为 `EXPIRED`（`terminal_reason` 为 `EXPIRED` 或 `SALE_STOPPED`），提交事务并返回 `false`；
     5. **额度分级校验**：
        - 若 `quota.getPaidCount() + waitlist.getNeedCount() > session.getMaxBuyLimit()`（用户已付款票数加上本次需求已超限购，永远不可能满足）：将候补更新为 `LIMIT_REJECTED`（`terminal_reason = 'QUOTA_LIMIT_EXCEEDED'`），提交事务并返回 `false`；
        - 若 `quota.getPaidCount() + quota.getHeldCount() + waitlist.getNeedCount() > session.getMaxBuyLimit()`（仅因用户手头有未付款订单暂时占着额度）：保持 `WAITING` 不变，直接返回 `false`；
     6. **连座查找与建单**：调用 `ContiguousSeatSelector` 在 `waitlist.getZoneCode()` 寻找 `needCount` 个连续可售座位；
        - 若未找到连续座位：保持 `WAITING` 不变，返回 `false`；
        - 若找到连续座位：按座位 ID 升序加锁复核 `AVAILABLE`，复用建单逻辑创建 `PENDING_PAYMENT` 订单（内部幂等键 `"wait:" + waitlistId`），占用额度与座位，并将候补状态更新为 `FULFILLED`、`fulfilled_order_id = orderId`。
2. **[新建测试]** `src/test/java/com/example/ticketcloud/application/WaitlistMatchingIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 当目标区域释放出足够连续座位时，`tryMatchSingleWaitlist` 在同一事务内生成 `PENDING_PAYMENT` 订单并将候补改为 `FULFILLED`。
- [ ] 对同一 `waitlistId` 并发或重复调用 `tryMatchSingleWaitlist`，最多只生成一笔订单。
- [ ] 用户 `paid_count` 满额时候补自动终止为 `LIMIT_REJECTED`；仅 `held_count` 满额时候补保留 `WAITING`，待其取消未付订单后下一轮仍可兑现。

---

### [TASK-21] 实现场次候补队列扫描与退票释放唤醒

- **估算**：1.5 天
- **前置依赖**：TASK-03, TASK-20
- **任务目标**：实现按 `(session_id, status, created_at, id)` 顺序扫描场次候补队列（队首暂时无法满足时不阻塞后续候选），并在订单取消/过期释放座位后触发候补撮合，同时配备定时扫描兜底。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `src/main/java/com/example/ticketcloud/waitlist/mapper/TicketWaitlistMapper.java`
   - 新增按场次游标查询 `WAITING` 候选列表的方法（利用 `idx_waitlist_match (session_id, status, created_at, id)`），以及查询已到期 `WAITING` 候补的方法（利用 `idx_waitlist_expiry (status, expire_time, id)`）。
2. **[新建类]** `src/main/java/com/example/ticketcloud/application/WaitlistScanJob.java`
   - 提供 `matchSessionWaitlists(Long sessionId)`：按 `created_at ASC, id ASC` 逐条调用 `waitlistMatchingService.tryMatchSingleWaitlist(id)`；若队首申请 2 连座但当前只有 1 个单座，队首返回 `false` 保持 `WAITING`，循环继续尝试后面申请 1 座的候补（不发生队头阻塞）；
   - 提供定时兜底扫描 `@Scheduled`，定期清理到期候补并补偿扫描有可用座位的活跃场次。
3. **[新建测试]** `src/test/java/com/example/ticketcloud/application/WaitlistRecoveryIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 队首申请 2 连座不可满足、队尾申请 1 座可满足时，释放 1 个单座后队尾成功兑现为 `FULFILLED`，队首继续保持 `WAITING`。
- [ ] 即使实时唤醒丢失，后台定时扫描也能在下一周期自动完成候补撮合。

---

### [TASK-22] 落地 Transactional Outbox 本地消息表与同事务事件写入

- **估算**：1.5 天
- **前置依赖**：TASK-21
- **任务目标**：落地 `sql/010_create_event_outbox.sql`，在“创建订单（写 `ORDER_EXPIRY_DUE` 事件）”与“关闭订单释放座位（写 `WAITLIST_WAKEUP` 事件）”的同一个 MySQL 事务内写入 `event_outbox` 表，实现业务落库与事件记录的 100% 原子性。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建 SQL]** `sql/010_create_event_outbox.sql`
   - 从 [02_DATA_DESIGN.md §3.3](02_DATA_DESIGN.md) 复制 `event_outbox` 建表 DDL。
2. **[新建类]**
   - `src/main/java/com/example/ticketcloud/messaging/model/OutboxEvent.java`
   - `src/main/java/com/example/ticketcloud/messaging/mapper/OutboxMapper.java`
   - `src/main/java/com/example/ticketcloud/messaging/service/OutboxService.java`（提供 `@Transactional(propagation = Propagation.MANDATORY)` 的 `recordOrderExpiryDue(Long orderId, LocalDateTime expiresAt)` 与 `recordWaitlistWakeup(Long sessionId)` 方法）。
3. **[修改已有]** `OrderCreationService.java` & `OrderClosingService.java`
   - 建单成功前调用 `outboxService.recordOrderExpiryDue(...)`；
   - 关单释放座位成功前调用 `outboxService.recordWaitlistWakeup(...)`。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/messaging/OutboxTransactionIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 建单事务成功提交时，`event_outbox` 表必然存在一条 `status = 'PENDING'`、`event_type = 'ORDER_EXPIRY_DUE'` 的记录；建单回滚时，`event_outbox` 无残留记录。
- [ ] 取消订单或超时关单释放座位提交时，`event_outbox` 表必然生成一条 `WAITLIST_WAKEUP` 记录。

---

### [TASK-23] 实现 RocketMQ 5.x Outbox 发布器与指数退避重试

- **估算**：1.5 天
- **前置依赖**：TASK-22
- **任务目标**：接入 RocketMQ 5.x 客户端，实现 `OutboxPublisher` 轮询 `event_outbox` 中到期待发的 `PENDING` 事件，在数据库事务外投递到 Broker（定时关单消息使用原绝对 `expiresAt` 时间戳），并根据 Broker 确认更新为 `SENT` 或执行指数退避重试直至 `FAILED`。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `pom.xml`、`src/main/resources/application.properties`、`deploy/compose.yml`
   - 引入 RocketMQ 5.x 客户端依赖与配置开关（`ticket.messaging.publisher.enabled`）。
2. **[新建类]** `src/main/java/com/example/ticketcloud/messaging/OutboxPublisher.java`
   - 按 `idx_outbox_due (status, next_attempt_at, id)` 批量读取 `status = 'PENDING' AND next_attempt_at <= UTC_TIMESTAMP(6)` 的记录；
   - **数据库事务外发送**：
     - `ORDER_EXPIRY_DUE`：发往 Topic `ticket-order-expiry-v1`，设置 RocketMQ 5.x 绝对定时投递时间戳 `expiresAt`（若 `expiresAt <= now` 则作为普通即时消息发送）；
     - `WAITLIST_WAKEUP`：发往 Topic `ticket-waitlist-v1`；
   - 收到 Broker 确认后：调用 `outboxMapper.markSent(id, sentAt)` 更新 `status = 'SENT'`；
   - 发送失败：调用 `outboxMapper.recordFailure(id, nextAttemptAt, sanitizedError, maxAttempts)`，`attempt_count + 1`，退避时间按 $1\text{s} \to 2\text{s} \to 4\text{s} \dots \le 60\text{s}$ 递增，达到上限（默认 10 次）转 `FAILED`。
3. **[新建测试]** `src/test/java/com/example/ticketcloud/messaging/OutboxPublisherIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] Broker 正常时，`PENDING` 事件被投递后状态变为 `SENT` 且 `sent_at` 非空。
- [ ] 模拟 Broker 不可达时，`attempt_count` 递增、`next_attempt_at` 延后、`last_error` 记录脱敏错误摘要，超过最大次数后变为 `FAILED`，且不影响前端继续下单。

---

### [TASK-24] 接入 RocketMQ 消费者与幂等可靠性验收

- **估算**：2 天
- **前置依赖**：TASK-23
- **任务目标**：实现 `OrderExpiryConsumer` 和 `WaitlistWakeupConsumer`，消费 RocketMQ 消息并调用 `OrderExpiryService` 与 `WaitlistScanJob`，验证重复投递幂等性与“Broker 宕机时数据库扫描兜底无缝接管”。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]**
   - `src/main/java/com/example/ticketcloud/messaging/OrderExpiryConsumer.java`（消费 `ticket-order-expiry-v1`，调用 `orderExpiryService.expireSingleOrder(orderId)`，事务提交后返回 ACK）
   - `src/main/java/com/example/ticketcloud/messaging/WaitlistWakeupConsumer.java`（消费 `ticket-waitlist-v1`，调用 `waitlistScanJob.matchSessionWaitlists(sessionId)`，事务提交后返回 ACK）
2. **[新建测试]** `src/test/java/com/example/ticketcloud/messaging/TaskDeliveryIT.java`
3. **[修改已有]** `docs/OPERATIONS.md`（补充 `FAILED` Outbox 事件重放 SQL 与监控说明）

#### ✅ 验收标准 Checklist（DoD）
- [ ] 同一条 `ORDER_EXPIRY_DUE` 或 `WAITLIST_WAKEUP` 消息被重复消费多次，订单不会重复释放，候补不会重复建单。
- [ ] 关闭 RocketMQ 时，依靠 `OrderExpiryJob` 和 `WaitlistScanJob` 数据库扫描仍能在周期内完成超时关单与候补兑现。

---

### [TASK-25] 全量发版演练、README 门面升级与发布检查单

- **估算**：1.5 天
- **前置依赖**：TASK-12, TASK-17, TASK-19, TASK-24
- **任务目标**：完成 M1~M3 全量 Docker Compose 联调、数据库 `001~010` 迁移与回退演练，并将根目录 `README.md` 升级为包含架构图、核心技术选型 Trade-off、防超卖锁序设计、10,000 座压测对比数据的简历级项目门面。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建文档]** `docs/RELEASE_CHECKLIST.md`
2. **[修改已有]** `README.md`、`deploy/compose.yml`、`docs/OPERATIONS.md`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 从空库执行 `001~010` 迁移并启动全套容器后，手动下单、自动连座、紧凑位图缓存、到期关单、候补自动兑现全链路测试通过。
- [ ] `README.md` 完整呈现系统架构、技术亮点与压测数据，可直接放上实习简历。

---

## M3+ · 大厂级高并发进阶强化（TASK-26 ~ TASK-28）

### [TASK-26] 接入 Caffeine 本地缓存构建三级座位图缓存（防 Redis 热 Key）

- **估算**：1 天
- **前置依赖**：TASK-16
- **任务目标**：在 `SeatMapService` 前增加一层极短 TTL（默认 1 秒）的 **Caffeine JVM 本地缓存**，形成 `Caffeine 本地缓存 (1s) → Redis (3s/24h) → MySQL` 三级缓存架构，把顶流场次十万级并发刷新座位图的热 Key 压力消化在应用内存层，防止单节点 Redis 网卡被打满。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `pom.xml` & `src/main/resources/application.properties`
   - 引入 `com.github.ben-manes.caffeine:caffeine`；新增配置 `ticket.seat-map.local-cache.enabled=true`、`ticket.seat-map.local-cache.ttl-ms=1000`、`ticket.seat-map.local-cache.max-size=500`。
2. **[新建类]** `src/main/java/com/example/ticketcloud/inventory/cache/LocalSeatMapCache.java`
   - 维护有界 Caffeine 缓存（按 `sessionId` 缓存 `CompactSeatMapResponse`，写入 1s 自动过期），提供 `get`、`put`、`invalidate(sessionId)`（在 `afterCommit` 失效 Redis 时同步清理本机缓存）。
3. **[修改已有]** `SeatMapService.java` & `RedisSeatMapCache.java`
   - 读路径升级为 `LocalSeatMapCache → RedisSeatMapCache → 受控回源 MySQL`；库存变更 `afterCommit` 同时失效本地缓存与 Redis 动态位图。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/application/LocalSeatMapCacheIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 1 秒内高频重复查询同一场次紧凑座位图，直接命中 Caffeine 本地内存，不触发 Redis 与 MySQL 请求。
- [ ] 下单或取消提交后，本机本地缓存与 Redis 同步失效，后续查询立即反映最新位图。

---

### [TASK-27] 应用无状态化与多实例分布式调度改造

- **估算**：1.5 天
- **前置依赖**：TASK-16, TASK-21, TASK-23
- **任务目标**：解除单机内存会话与单机定时扫描限制，支持 Nginx 后挂载多台无状态 `app` 实例水平扩容：
  1. 引入 **Spring Session + Redis**，登录会话跨实例共享，任意节点重启不掉登录；
  2. 为 `OrderExpiryJob`、`WaitlistScanJob`、`OutboxPublisher` 接入 **Redisson 分布式锁**（Redis 不可用时平滑退化本地执行），避免多实例重复抢扫同一批任务。

#### 📦 交付物清单（新建 / 修改文件）
1. **[修改已有]** `pom.xml` & `src/main/resources/application-prod.properties` & `deploy/compose.yml`
   - 引入 `spring-session-data-redis`，在 `prod` Profile 下启用 Redis 会话存储（开发环境默认保持无外部强依赖便于本地单测）。
2. **[新建类]** `src/main/java/com/example/ticketcloud/common/resilience/DistributedJobLock.java`
   - 封装基于 Redisson `tryLock(0, leaseSeconds, TimeUnit.SECONDS)` 的非阻塞分布式任务锁（`runWithLock(lockKey, leaseSeconds, runnable)`），同一周期内多实例只允许一个节点执行扫描。
3. **[修改已有]** `OrderExpiryJob.java`、`WaitlistScanJob.java`、`OutboxPublisher.java`
   - 定时扫描入口接入 `DistributedJobLock`。
4. **[新建测试]** `src/test/java/com/example/ticketcloud/common/DistributedJobLockTest.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 多实例并发触发同一批扫描任务时，仅抢到分布式锁的实例执行扫描，其余实例安全跳过。
- [ ] `prod` Profile 配置启用 Redis 共享会话，Nginx 轮询转发多实例时会话与 CSRF 状态完全一致。

---

### [TASK-28] 接入热门场次 MQ 异步建单削峰（202 排队 + 平稳落库）

- **估算**：2 天
- **前置依赖**：TASK-16C, TASK-24
- **任务目标**：在 `TASK-16C`（Redis + Lua 原子预扣）基础上，为热门秒杀场次引入 **RocketMQ 异步建单削峰** 模式：Lua 预扣成功后立即向 RocketMQ 投递建单消息并向前端返回 `202 Accepted`（含 `orderToken` / `idempotencyKey`），消费者按 MySQL 可承受的恒定并发速率平稳执行 `OrderCreationService` 落库；若落库异常则自动执行 Lua 回滚预扣，前端通过轮询订单状态获取最终成单结果。

#### 📦 交付物清单（新建 / 修改文件）
1. **[新建类]**
   - `src/main/java/com/example/ticketcloud/messaging/AsyncOrderProducer.java`（向 Topic `ticket-async-order-v1` 发送预扣通过的建单消息）
   - `src/main/java/com/example/ticketcloud/messaging/AsyncOrderConsumer.java`（受控并发消费，调用 `OrderCreationService` 落库；失败则调用 `RedisInventoryPreDeductService.rollbackPreDeduct` 补偿）
   - `src/main/java/com/example/ticketcloud/web/dto/OrderAcceptedResponse.java`（202 排队响应：`status = "QUEUED"`、`idempotencyKey`）
2. **[修改已有]** `OrderPlacementService.java`、`TicketOrderController.java`、`src/main/resources/application.properties`
   - 新增开关 `ticket.order.async-queue.enabled`（默认 `false` 保持同步 201/200，热门秒杀模式开启后已预热场次返回 `202 Accepted`），并提供按 `Idempotency-Key` 查询排队结果接口 `GET /api/v1/orders/by-idempotency-key/{key}`。
3. **[新建测试]** `src/test/java/com/example/ticketcloud/messaging/AsyncOrderQueueIT.java`

#### ✅ 验收标准 Checklist（DoD）
- [ ] 开启异步削峰后，热门场次下单在 Lua 预扣通过后立即返回 `202 Accepted`，消费者异步完成 MySQL 落库后可通过幂等键查到完整订单。
- [ ] 消费者重复消费同一条建单消息时由 `UK(user_id, idempotency_key)` 保证幂等不重复建单；落库失败时自动回滚 Redis 预扣库存。
