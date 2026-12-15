# 01 · Ticket-Core v1 架构与工程规范

| 项目 | 基线 |
|---|---|
| 状态 | v1 研发基线 |
| 仓库 | ticket-cloud · main · 27c925d |
| 适用阶段 | M1 交易闭环、M2 连座与查询优化、M3 候补与可靠任务 |
| 数据设计 | [02 数据与存储设计](02_DATA_DESIGN.md) |

## 1. 交付范围

用户可注册和登录，浏览演出及场次，手动选座、自动连座、建单、模拟支付、取消、查询订单和申请候补。管理员可维护演出、配置座位、发布停售和查询订单。系统须能处理过期释放、竞争购买、重复请求和后台任务恢复。

| 阶段 | 功能交付 | 发布准入 |
|---|---|---|
| M1 | 交易闭环、正式管理入口、列表、页面 | 真实 MySQL 事务验收、权限、部署和恢复演练 |
| M2 | 自动连座、紧凑座位图、Redis/Redisson（含 Lua 预扣）、Sentinel 限流熔断及压测 | 连座正确性、缓存与预扣故障降级、429/503 防护和同口径性能对照 |
| M3 | 数据库候补、RocketMQ 与 outbox、以及高并发进阶（Caffeine 三级缓存、无状态多实例、MQ 异步建单削峰） | 先验收数据库撮合，再验收消息重复、失败和恢复，以及三级缓存与异步削峰 |

M1、M2 可独立发布。真实支付、退款、转售与微服务拆分属于后续版本。

## 2. 现状盘点

✅ 表示已接通该功能调用链。🚧 表示部分能力就绪。⬜ 表示基线中未发现对应实现。状态据已跟踪文件判定，历史手工验证和本轮静态盘点分别记录。

| 模块 | 状态 | 真实代码与现状 | 遗留工作 |
|---|---|---|---|
| 身份认证 | ✅ 已完成 | [AuthController](../src/main/java/com/example/ticketcloud/web/AuthController.java)、[SecurityConfig](../src/main/java/com/example/ticketcloud/identity/config/SecurityConfig.java) 提供注册、会话登录、退出、身份查询、CSRF 和 ADMIN 路由保护 | 统一安全错误响应，验证生产 Cookie 与权限矩阵 |
| 公共目录 | 🚧 开发中 | [TicketShowController](../src/main/java/com/example/ticketcloud/web/TicketShowController.java) 提供演出详情及公开场次；[SeatQueryService](../src/main/java/com/example/ticketcloud/application/SeatQueryService.java) 查询 PUBLISHED、STOPPED 场次座位 | 增加演出列表并明确可见性。当前演出详情直接按 ID 查询 |
| 管理与布局 | 🚧 开发中 | [TicketSessionController](../src/main/java/com/example/ticketcloud/web/TicketSessionController.java) 接通发布、停售；[TicketShowController](../src/main/java/com/example/ticketcloud/web/TicketShowController.java) 和场次 Controller 有 ADMIN 限制的开发入口 | 正式管理创建与草稿编辑、生产关闭开发入口 |
| 手动下单 | ✅ 已完成 | [OrderPlacementService](../src/main/java/com/example/ticketcloud/application/OrderPlacementService.java) 规范化并处理幂等；[ManualOrderCreationService](../src/main/java/com/example/ticketcloud/application/ManualOrderCreationService.java) 执行限购、计价、写订单明细和占座 | 并发回归，评审幂等查询锁与候补共用的建单逻辑 |
| 本人订单及取消 | 🚧 开发中 | [TicketOrderController](../src/main/java/com/example/ticketcloud/web/TicketOrderController.java) 已接通详情与取消；[OrderCancellationService](../src/main/java/com/example/ticketcloud/application/OrderCancellationService.java) 已有释放事务 | 本人和管理订单列表；将既有取消 HTTP 及回滚场景纳入自动化 |
| 模拟支付与过期 | 🚧 开发中 | [TicketOrderService](../src/main/java/com/example/ticketcloud/booking/service/TicketOrderService.java)、[TicketUserQuotaService](../src/main/java/com/example/ticketcloud/booking/service/TicketUserQuotaService.java)、[TicketSessionSeatService](../src/main/java/com/example/ticketcloud/inventory/service/TicketSessionSeatService.java) 已有三项支付更新；取消可在到期后转 EXPIRED | 支付入口、事务编排、定时关单及失败补扫 |
| 自动连座 | ⬜ 未开始 | [下单请求 DTO](../src/main/java/com/example/ticketcloud/web/dto/CreateOrderRequest.java) 接收手选座位；[座位 DDL](../sql/003_create_ticket_session_seat.sql) 已有连座所需位置字段 | 分组和连续窗口算法、自动下单及并发验证 |
| 座位图缓存 | ⬜ 未开始 | [TicketSessionController](../src/main/java/com/example/ticketcloud/web/TicketSessionController.java) 提供普通 JSON 座位查询 | 紧凑格式、Redis、预热、失效及容量验证 |
| 候补与消息 | ⬜ 未开始 | [现有 SQL](../sql/) 截至订单明细；[pom.xml](../pom.xml) 未声明消息依赖 | 候补持久化和匹配、outbox、RocketMQ |
| 页面、测试、部署 | ⬜ 未开始 | 已跟踪文件有 Maven Wrapper 和测试依赖，可用的项目内页面、测试套件和发布流水线待建设 | 页面闭环、自动化测试、发布与恢复运行手册 |

## 3. 技术栈与运行边界

基线为 Java 21、Spring Boot 4.1.2、Spring Web MVC、Spring Security、Bean Validation、MyBatis Starter 4.0.0、MySQL Connector/J 和 Maven Wrapper。精确依赖版本以 [pom.xml](../pom.xml) 为准。MySQL 8.4 是目标部署版本。Redis / Redisson（座位图缓存、分布式信号量与热门场次 Lua 原子预扣）、Sentinel（单体接口限流与回源熔断降级）和 RocketMQ 5.x（支持原生毫秒级绝对定时消息投递）随阶段启用，客户端与服务端版本在接入任务中锁定。工程采用模块化单体（Modular Monolith）架构，通过包级限界上下文隔离各领域模块，避免过早引入分布式事务（2PC/Seata）带来的吞吐量损耗，同时保留按模块边界拆分为微服务的演进能力。

```mermaid
flowchart LR
  Browser[用户与管理员浏览器] --> Nginx[HTTPS 入口]
  Nginx --> App[Spring Boot 模块化单体]
  App --> DB[(MySQL 交易与任务事实)]
  App -. M2 查询 .-> Redis[(Redis 可重建快照)]
  App -. M3 发布与消费 .-> MQ[RocketMQ]
  App --> Observe[日志 健康检查与指标]
```

```mermaid
flowchart TD
  Web[web 与认证过滤器] --> UseCase[application 用例编排]
  Web --> Identity[identity 身份与角色]
  UseCase --> Catalog[catalog 演出场次]
  UseCase --> Inventory[inventory 座位与布局]
  UseCase --> Booking[booking 订单明细与配额]
  UseCase -. M3 .-> Waitlist[waitlist 候补]
  UseCase --> Clock[common 数据库时钟与错误]
  Scheduler[定时任务与消息消费者] --> UseCase
  Catalog --> SQL[各模块 Service 与 Mapper]
  Inventory --> SQL
  Booking --> SQL
  Waitlist --> SQL
```

## 4. 模块契约与事务

- Web 从 Spring Security 认证上下文取得用户身份，完成输入转换与 HTTP 映射。API DTO 放在 web/dto。表模型由拥有该表的模块维护。
- application 通过模块 Service 组织跨模块读写。Mapper 只由所属模块调用。历史跨包导入按功能评审清理，依赖图表示目标约束。
- 一次交易使用同一 MySQL 数据源。用例入口承担事务边界，内部强依赖事务的更新用 MANDATORY。异步任务通过独立 Bean 进入相同用例。
- **锁粒度与顺序约束**：为避免同一场次在数据库层被单行排他锁串行化，**支付、取消与超时关单不加场次排他锁**，直接按 `用户场次额度 → 订单 → 座位（按 current_order_id 索引或主键升序）` 顺序加锁；**下单与候补撮合**读取或使用共享锁（`FOR SHARE`）校验场次状态，随后按 `用户场次额度 → 幂等订单/候补记录 → 座位（按 ID 升序）` 顺序加排他锁。只有管理员修改场次、初始化座位、发布或停售时才对 `ticket_session` 加 `FOR UPDATE` 排他锁。用户额度行采用 `INSERT ... ON DUPLICATE KEY UPDATE`（或 `INSERT IGNORE`）原子准备后再 `FOR UPDATE` 锁定，杜绝 InnoDB RR 隔离级别下空行 `FOR UPDATE` 产生的间隙锁死锁。
- 事务获得必要锁后读取数据库 UTC 时间，同一用例复用该时间。支付资格要求当前时间严格早于截止。已有未到期订单在停售后仍可支付。
- 订单、座位、配额的条件更新检查影响行数。副作用失败使交易整体回滚。**已过期支付请求在事务内完成 `EXPIRED` 状态流转、座位释放与额度归还并通过类型化结果正常提交事务，由 Controller 在事务提交后映射为 HTTP 409（不得在事务内直接抛出未声明 `noRollbackFor` 的 RuntimeException 导致释放回滚）**。Redis 失效通过 `TransactionSynchronizationManager`（`afterCommit`）在事务提交之后触发，可靠事件由同事务 outbox 记录并在事务外投递。

## 5. 工程规范

| 领域 | v1 约定 |
|---|---|
| Java | 类和 DTO 用 PascalCase，方法和字段用 camelCase；业务方法使用动词和领域对象，例如 markPendingOrderPaid。构造注入和 final 依赖。Mapper 多参数用显式 @Param |
| SQL | 表、列、索引用 snake_case。主外键类型一致。状态与时钟条件写入 UPDATE，行数由 Service 验证。编号迁移附执行顺序、检查查询与回退条件 |
| API | 延续 /api/v1；ID 与金额按字符串输出，时间按 UTC ISO 8601。路径、响应兼容与状态码在接口文档逐项定义 |
| 异常 | 当前 Controller 按端点映射异常。目标以全局异常映射处理校验、业务冲突和未知错误，Spring Security 分别处理 401 与 403，同步输出 error.code、error.message、requestId。事务内数据库不变量异常保留原因并外抛 |
| 日志 | 使用参数化日志，关联 requestId、orderId、sessionId、task/eventId；故障日志包含失败阶段和重试次数。密码、Cookie、CSRF、数据库凭据禁止进入日志 |
| Git | 一个提交对应可审查的变更，沿用 feat、fix、test、docs、refactor 前缀并写清业务对象。提交前核对 diff，评审记录任务编号、迁移影响、执行过的用例和回退方式 |
| 测试 | 单元测试覆盖算法边界；真实 MySQL 验证事务及 DDL；HTTP 验证身份、幂等与状态。并发场景用独立连接，提交后核对各表事实 |

## 6. 运行与验收约束

应用依赖的连接参数按环境覆盖。生产入口用 HTTPS，数据库、Redis 与 Broker 只在内部网络暴露。部署前验证凭据来源、备份可恢复和开发路径禁用。健康探针、日志、任务积压和依赖超时分别提供诊断依据。缓存、消息功能逐阶段启用，数据库扫描持续承担恢复职责。
