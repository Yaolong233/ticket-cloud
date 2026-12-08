# 04 · Ticket-Core v1 核心业务详细设计

基线 main / 27c925d。本文定义剩余研发的目标行为。[架构](01_ARCHITECTURE.md) · [数据设计](02_DATA_DESIGN.md) · [接口](03_API_SPEC.md) · [任务清单](05_DEV_ROADMAP.md)。

## 4.1 交易不变量与并发策略

以 MySQL 事务提交为事实。为消除同一场次单行排他锁导致的全局串行化瓶颈，按操作类型划分锁粒度与固定加锁顺序：
- **支付、取消与超时关单**：已有未到期订单不依赖场次实时售卖状态，**不对 `ticket_session` 加排他锁**，严格按 `用户场次额度（FOR UPDATE） → 订单（FOR UPDATE） → 座位（按 (session_id, current_order_id, status) 索引条件更新）` 顺序执行。
- **手动下单、自动连座下单与候补撮合**：先读取或以共享锁（`FOR SHARE`）核验场次状态与售卖时间窗口，随后严格按 `用户场次额度（FOR UPDATE） → 已有幂等订单或候补记录（FOR UPDATE） → 座位（按主键 ID 升序 FOR UPDATE）` 顺序执行。只有管理员修改场次、初始化布局、发布或停售时才对 `ticket_session` 加 `FOR UPDATE` 排他锁。
- **用户额度行无死锁初始化**：在 MySQL InnoDB `REPEATABLE READ` 隔离级别下，禁止对不存在的 `(user_id, session_id)` 先执行 `SELECT ... FOR UPDATE` 再 `INSERT`（会触发 Gap Lock + Insert Intention Lock 死锁，或抛出 `DuplicateKeyException` 污染外层订单幂等键异常捕获）。统一采用 `INSERT INTO ticket_user_quota (user_id, session_id, held_count, paid_count) VALUES (?, ?, 0, 0) ON DUPLICATE KEY UPDATE held_count = held_count`（或 `INSERT IGNORE`）确保行存在，再执行 `SELECT ... FOR UPDATE` 锁定并校验额度，确认首次请求后才增加 `held_count`。

应用事务中只有数据库操作。行数不符抛异常，外层回滚。数据库死锁或可重试锁超时由事务外入口最多重试两次，初始建议随机退避 20～80 ms，耗尽映射 503，客户端复用原幂等键。响应丢失时首先重查已提交事实。数据不一致、身份、校验、额度冲突不参与自动重试。日志记录业务编号、阶段与受影响行数。

## 4.2 支付、取消与过期释放

对应 API-13、API-14 及 02 §2.1。拟新增 OrderPaymentService、OrderExpiryService、OrderExpiryJob。支付、取消和扫描共用 OrderClosingService 的事务内状态更新、座位释放与额度归还步骤。当前取消行为维持原契约。

```mermaid
stateDiagram-v2
    [*] --> PENDING_PAYMENT
    PENDING_PAYMENT --> PAID: 本人支付且 now 小于截止
    PENDING_PAYMENT --> CANCELLED: 本人取消且 now 小于截止
    PENDING_PAYMENT --> EXPIRED: 锁后 now 达到截止
    PAID --> PAID: 重复支付
    CANCELLED --> CANCELLED: 重复取消
    EXPIRED --> EXPIRED: 重复关单
```

```mermaid
sequenceDiagram
    participant C as 订单 Controller 或扫描任务
    participant T as 交易用例
    participant D as 模块 Service 和 MySQL
    C->>T: 订单 ID 和操作类型
    T->>D: 点查后依次锁场次、额度、订单
    T->>D: 查询数据库 UTC 时间
    alt 待支付且仍有资格
        T->>D: 订单 PAID、座位 SOLD、额度转移
    else 待支付且到期
        T->>D: EXPIRED、释放座位并归还额度
    else 终态或扫描提前
        T->>T: 按操作返回业务结果
    end
    T-->>C: 事务提交后交付结果
```

1. 入口校验正数 ID，从认证身份获得 userId。本人请求用 userId+id 点查；扫描通过受信任的内部查询取归属。依次锁用户场次额度、锁订单并复核归属、场次与状态。
2. 已支付的付款返回原结果。取消操作对 CANCELLED、EXPIRED 返回原订单。其余不允许的状态映射为业务冲突；扫描遇终态跳过。
3. 对 PENDING_PAYMENT 从数据库取 now 一次。**支付时若 `now >= expire_time`，必须在当前事务内调用关单逻辑完成 `EXPIRED` 状态流转、释放座位并归还额度，然后返回一个显式业务结果对象（如 `OrderPaymentResult.expired(order)`）让 `@Transactional` 正常提交事务；Controller 在事务提交后检测到该结果再映射为 HTTP `409 ORDER_EXPIRED`（严禁在事务内直接抛出未配置 `noRollbackFor` 的 RuntimeException，否则会导致过期释放被回滚）**。取消在截止前记 CANCELLED，否则记 EXPIRED。
4. 支付执行 markPendingOrderPaid(orderId, now)、markHeldSeatsSoldByOrder(sessionId, orderId, seatCount)、moveHeldQuotaToPaid(userId, sessionId, seatCount)。预期分别一行、seatCount 行、一行（依赖 `008` 索引 `idx_seat_session_order_status` 精确锁本单座位）。响应从更新后的状态生成。支付时间写库，沿用 API-14 当前 DTO 字段。
5. 扫描每 10 秒读取到期候选，默认每批 100，按 expire_time,id 游标，设置单轮时间预算。候选查询和逐笔事务分离。从上次已处理游标续扫，到尾部重新覆盖，重启从数据库回查。单笔失败记录后继续；异常订单不会占住整个批次。多实例可能选中同一订单，行锁及终态使重复处理安全。

**验收边界。** 同一截止时刻拒绝支付，等待场次锁期间越过截止也拒绝。停售不阻断已有有效订单。支付与取消竞争只生成一个终态。人为制造座位数不符、held_count 不足，HTTP 500 后用独立连接比对三表快照。订单释放后再次执行旧任务，后继订单必须仍持有新占用。

## 4.3 管理维护、公开目录与订单查询

对应 API-06～08、API-11～12、API-15～22。复用现有演出、场次、布局及发布服务，控制层新增目录和正式管理入口。

```mermaid
flowchart TD
    A[管理员编辑或发布] --> B[检查身份及请求字段]
    B --> C[锁场次并复核状态]
    C -->|草稿| D[合并字段或初始化布局]
    D --> E[检查售卖时间及座位布局后发布]
    C -->|已发布且请求停售| F[标记 STOPPED]
    E --> G[提交后进入公开目录]
    F --> G
```

- 创建场次为 DRAFT。修改按字段是否出现合并，再验证完整时间关系和限购。缺失字段保留原值；必填领域字段显式 null 拒绝，可空演出描述和海报允许清空。座位初始化接口将 `zoneCode` 统一执行 `trim().toUpperCase(Locale.ROOT)` 归一，并采用 MyBatis 批量插入（分批 `<foreach>`）以支撑万座级场次快速建库；重复布局初始化返回冲突，失败时整批回滚。
- 初始化与发布共用场次行锁。发布验证布局非空、座位记录归属及约束，通过条件 UPDATE 转 PUBLISHED。停售仅从 PUBLISHED 转 STOPPED。已发布布局冻结。生产关闭 /api/dev，正式接口复用已有事务。
- 公开演出列表和详情用 EXISTS 检查至少一个 PUBLISHED 或 STOPPED 场次。按演出 ID 倒序分页。演出场次遵循现有顺序 start_time,id，存在但无公开场次时返回空数组。座位端点缺失或草稿返回 404。
- 本人订单列表的过滤条件由认证身份生成，管理列表限 ADMIN，支持场次和状态过滤。查询与计数使用相同过滤条件，按 created_at,id 倒序。查询属于其他用户的订单返回 404。
- 全局错误处理区分无效参数、缺失、业务冲突和内部故障。过滤器负责 CSRF 和鉴权失败，使用同一错误信封。测试匿名访问、普通用户越权、错误方法、空筛选结果、并发编辑与发布、相同创建时间跨页。

## 4.4 用户与管理页面

```mermaid
sequenceDiagram
    participant U as 浏览器
    participant A as 会话接口
    participant O as 订单接口
    U->>A: 获取 CSRF、登录、重新获取 CSRF
    U->>O: 下单及 UUID 幂等键
    O-->>U: 订单及服务端截止时间
    U->>O: 支付或取消
    U->>O: 查详情并刷新显示
```

M1 使用仓库同源静态页面和原生 JS。共用请求函数负责 JSON、Cookie、CSRF 及错误码映射。一个购买意图持有同一 UUID，重复提交和网络恢复沿用，用户改变选择才换键。下单冲突刷新座位。倒计时为展示，以详情状态和服务器判断为准。页面对登录失效重新登录，对支付响应断开查详情，对限流提示稍后重试。管理侧以登录后的角色决定显示入口，最终授权由服务端完成。M2 加自动模式和紧凑图，M3 加候补及兑现订单入口。

## 4.5 自动连座

对应 API-10。拟新增 ContiguousSeatSelector，现有编排承接手选与自动两种模式，候补共用纯选择函数与事务内建单操作。

```mermaid
sequenceDiagram
    participant S as 下单编排
    participant I as 座位 Service
    participant F as 连座选择器
    S->>I: 加锁后按区查询候选
    I->>F: 排、段、位置和座位状态
    F-->>S: 连续窗口或无解
    S->>I: 按主键加锁并复核
    S->>S: 写订单、明细、库存及额度
```

```text
验证恰好一种选座模式，摘要包含场次与模式
手选继续使用基线已排序座位列表和原摘要格式
自动摘要以固定字段顺序编码区域及 count
按 row_no、segment_no、position_no、id 遍历指定区域的座位
遇到段变化、位置间隔或不可售座位时清空连续窗口
累积到 count 时取首个窗口，将 ID 升序锁定并复验场次及状态
按数据库价格创建订单与明细，写额度和占座
```

无解返回 SEAT_UNAVAILABLE。已成功请求重试先返原订单，即使后来停售或座位失效。异参同键冲突。`zoneCode` 在 `OrderRequestNormalizer` 中统一执行 `trim().toUpperCase(Locale.ROOT)` 归一化后再计算 `requestHash` 及查询数据库，保证事务外幂等摘要计算与事务内数据库匹配完全一致。测试跨排、跨段、断号、同名排、区大小写规范、非法 count，以及自动和手动同时争同一座位。

## 4.6 座位图与缓存

对应 API-09、23 和 02 §4。拟新增 SeatMapService 与 RedisSeatMapCache。普通 JSON 路径提供完整座位状态。紧凑模式必须验证 offset 从 0 连续排列。

```mermaid
sequenceDiagram
    participant Q as 座位图查询
    participant R as Redis
    participant D as MySQL
    Q->>D: 校验场次可见和布局版本
    Q->>R: 读取布局与动态快照
    alt 版本与长度匹配
        R-->>Q: 返回同版本结果
    else 缺失或故障
        Q->>D: 有界回源读取整场快照
        Q->>R: 整体写入并设置 TTL
    end
```

布局按 offset 排列，以 02 规定的低位优先编码可售状态。动态位图来自一条查询的完整快照并带 asOf。缓存读取校验反序列化、版本和长度，损坏视为 miss。采用进程内单场锁/信号量（`ConcurrentHashMap<Long, Semaphore>`）与全局回源信号量限制单场重建并发和全局回源，等待超时或过载返回 503。**库存事务提交后通过 `TransactionSynchronizationManager.registerSynchronization`（`afterCommit` 回调）失效动态 key**，避免事务未提交前删除缓存引发并发回源写入旧快照；删除失败记录日志并由 3 秒 TTL 收敛。不承诺缓存与交易实时同步。预热检查场次和权限，重复执行可返回同一布局版本。测试按位一致、Redis 宕机、清空 Key、过期并发回源，以及旧快照可售但数据库已占用。

## 4.7 候补申请、取消与撮合

对应 API-24～26 和 02 §3.2。新增 WaitlistService、WaitlistMatchingService、WaitlistScanJob。按已确定的区域连续选择，候补数量 1～2。

```mermaid
stateDiagram-v2
    [*] --> WAITING
    WAITING --> CANCELLED: 本人撤销
    WAITING --> EXPIRED: 到期或停售
    WAITING --> LIMIT_REJECTED: 已支付额度永久不足
    WAITING --> FULFILLED: 同事务建待支付订单
    WAITING --> WAITING: 暂缺座位或额度
```

1. 申请先复查幂等。锁场次，验证售卖、区域、截止和同用户同场同区无另一 WAITING。按用户键唯一约束持久化。候补截止取场次售卖截止，提前停售在事务中另行判断。
2. 释放事务完成后发出唤醒，另设周期扫描兜底。按 created_at,id 扫描场次内候选，单轮限制候选数和执行时间并续游标。无法满足的申请保留，后续候选仍可尝试。页面说明这一规则。
3. 每条候补独立事务，按场次、配额、候补加锁并重读。订单已兑现或申请已关闭则结束。到期或停售写 EXPIRED，停售记录 SALE_STOPPED。
4. paid_count + need_count 超限转 LIMIT_REJECTED；仅 held_count 导致不足保留 WAITING。找到连续座位后复用订单创建，内部键 wait:<id>，同时更新 fulfilled_order_id 和状态。任一写入失败回滚，留待扫描。
5. 用户取消持场次与申请锁并查归属。已取消重复返回原状态，其他终态按 API 契约冲突。待兑现与取消竞争时由先获取场次锁的有效事务决定结果。

**验收边界。** 双唤醒最多兑现一次，同时售卖不能超卖。故障回滚保留 WAITING。验证队首不可满足不会阻塞后续申请，临时限购可恢复、已付限购终止、停售后不再兑现。

## 4.8 Outbox、消息与运行故障

对应 02 §3.3、§4。新增 OutboxService、OutboxPublisher 和任务消费者，事件类型与信封以数据设计为准。

```mermaid
sequenceDiagram
    participant T as 业务事务
    participant D as MySQL Outbox
    participant P as 发布器
    participant M as Broker
    participant C as 消费者
    T->>D: 与业务写入一同提交事件
    P->>D: 查询到期待发记录
    P->>M: 使用原事件 ID 投递
    M-->>P: 确认
    P->>D: 记 SENT
    M->>C: 投递或重复投递
    C->>T: 执行关单或撮合用例
    T-->>C: 事务提交
    C-->>M: 确认消费
```

发布器先读取有界批次，在数据库事务外发送，确认后条件更新 SENT。发送失败记录次数、下次时间和脱敏摘要，初始退避从 1 秒指数增至最多 60 秒，默认 10 次后 FAILED，具体参数随部署配置评审。发布确认后宕机会重投同事件 ID，业务终态保证幂等。过期延迟事件不再延长，已到截止时由数据库扫描补查。消费者校验事件版本、类型、ID 和时间；无效事件保留诊断并进入错误处理。事务成功后才确认，有效事件失败可重试。数据库扫描保留。验收 Broker 断开、发送确认后崩溃、重复消费、提交后确认前崩溃、手动重放和重启补偿。

## 4.9 发布、观测与恢复

```mermaid
flowchart LR
    A[在独立库恢复备份并迁移] --> B[部署目标构建]
    B --> C{健康与交易冒烟}
    C -->|通过| D[放行并观察]
    C -->|失败| E[停止切换并回退应用]
```

部署只公开 HTTPS 入口，数据库、Redis、Broker 使用私网与分离凭据。按需启用 M2/M3 配置。应用状态指标包含 HTTP 错误、交易回滚、扫描积压、缓存回源、候补和 outbox 延迟。发布前持有版本化迁移、备份和回退版本，使用独立环境演练恢复。业务回退优先退应用，保留兼容新增表及已提交事件。验收从管理员发布演出到付款查单，同时确认开发入口、Cookie 安全属性、日志脱敏与重启恢复。
