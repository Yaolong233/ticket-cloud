# 02 · Ticket-Core v1 数据与存储设计

| 项目 | 基线 |
|---|---|
| 仓库 | ticket-cloud · 27c925d |
| 数据库目标 | MySQL 8.4、InnoDB、utf8mb4 |
| 依赖 | [01 架构与工程规范](01_ARCHITECTURE.md) |
| 执行状态 | 现有 SQL 为仓库基线，本文的 008–010 为待实施迁移 |

## 1. 数据模型

```mermaid
erDiagram
  TICKET_SHOW ||--o{ TICKET_SESSION : 包含
  TICKET_SESSION ||--o{ TICKET_SESSION_SEAT : 配置
  APP_USER ||--o{ TICKET_USER_QUOTA : 按场次计数
  TICKET_SESSION ||--o{ TICKET_USER_QUOTA : 限购
  APP_USER ||--o{ TICKET_ORDER : 创建
  TICKET_SESSION ||--o{ TICKET_ORDER : 归属
  TICKET_ORDER ||--o{ TICKET_ORDER_ITEM : 包含
  TICKET_SESSION_SEAT ||--o{ TICKET_ORDER_ITEM : 历史购买
  TICKET_ORDER o|..o{ TICKET_SESSION_SEAT : 当前归属应用约束
```

```mermaid
erDiagram
  APP_USER ||--o{ TICKET_WAITLIST : 申请
  TICKET_SESSION ||--o{ TICKET_WAITLIST : 撮合
  TICKET_ORDER o|--o| TICKET_WAITLIST : 兑现
  EVENT_OUTBOX {
    bigint id PK
    char event_id UK
    varchar event_type
    varchar status
    json payload
    datetime next_attempt_at
  }
```

上图第一张为现有关系。座位的 current_order_id 在现有 DDL 中由应用维护。第二张为 M3 新增关系，outbox 载荷引用业务 ID，消费者用业务用例重查当前状态。

## 2. 现有表与索引用途

| 表 | 可执行结构定义 | 主键、索引与用途 |
|---|---|---|
| ticket_show | [001](../sql/001_create_ticket_show.sql) | 主键 id 用于详情与标识 |
| ticket_session | [002](../sql/002_create_ticket_session.sql) | (show_id,start_time) 供演出下的场次查询和时间排序 |
| ticket_session_seat | [003](../sql/003_create_ticket_session_seat.sql) | 场次内 offset 唯一；场次、区、排、段、位置唯一并支撑按区取布局；场次、区、排、座号唯一用于展示定位 |
| app_user | [004](../sql/004_create_app_user.sql) | username 唯一，供登录点查并保障重复注册冲突 |
| ticket_user_quota | [005](../sql/005_create_ticket_user_quota.sql) | (user_id,session_id) 复合主键，额度更新与锁定按该键定位 |
| ticket_order | [006](../sql/006_create_ticket_order.sql) | (user_id,idempotency_key) 保证重试唯一；(user_id,created_at,id) 支撑本人列表；(status,expire_time,id) 支撑关单批次扫描 |
| ticket_order_item | [007](../sql/007_create_ticket_order_item.sql) | 唯一 (order_id,session_seat_id) 保障单内座位唯一，也支撑按订单取明细；座位 FK 维护历史引用 |

初始化只在空库执行一次。下列命令在仓库根目录运行，客户端从提示读取密码。已有环境先用 SHOW CREATE TABLE 核对列、约束和索引，再按迁移编号增量执行。

```sh
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS ticket_cloud CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci"
cat sql/00{1,2,3,4,5,6,7}_*.sql | mysql -u root -p
```

### 2.1 跨表不变量

- 场次满足 sale_start_time < sale_end_time <= start_time。手动订单有效期为建单判定时刻加 15 分钟，最多到开演。
- PENDING_PAYMENT 对应本订单 HELD 座位及待支付额度；PAID 座位 SOLD，保留 current_order_id 且清空 hold_until。取消和到期只释放归属当前订单的 HELD 座位。
- quota.held_count 与待支付订单票数汇总相符，paid_count 与已支付订单票数汇总相符。订单 seat_count 与明细行数相符，total_amount 等于明细成交价之和。金额使用 DECIMAL/BigDecimal。
- 应用连接和 SQL 时间统一 UTC，业务时间以 UTC_TIMESTAMP(6) 为准。DATETIME(6) 本身无时区，HTTP 层转换为 UTC ISO 8601。
- 历史订单保留演出、场馆、开演与成交价格快照。用户幂等键为 user: 加规范化 UUID。候补建单内部键使用 wait: 加候补 ID。

## 3. 待新增迁移

下面 SQL 是可单独保存并执行的迁移定义，按 008–010 顺序执行一次。新增索引在测试数据上验证执行计划后纳入发版。

### 3.1 008 · 库存交易和管理查询索引（M1）

```sql
USE ticket_cloud;

ALTER TABLE ticket_session_seat
  ADD INDEX idx_seat_session_order_status (session_id, current_order_id, status)
  COMMENT '定位本单待释放或待售出的座位';

ALTER TABLE ticket_order
  ADD INDEX idx_order_session_status_created (session_id, status, created_at, id)
  COMMENT '管理端按场次和状态查询及稳定排序';
```

库存索引 `idx_seat_session_order_status` 服务于支付（`markHeldSeatsSoldByOrder`）与取消/关单（`releaseHeldSeatsByOrder`）两条批量更新，**防止因缺少 `current_order_id` 索引导致 `UPDATE` 扫描并锁住整场所有座位行**，必须在 M1 第一项交易任务（TASK-01）开始前优先执行。管理索引面向场次与状态同时给定时的查询，只有场次或只有状态时，用 EXPLAIN 检查实际排序代价，按测量决定是否补索引。紧凑布局首版使用不可变布局版本 1。上线前审核 offset 是否连续，发现稀疏布局时继续提供普通 JSON，待通过独立数据迁移后开放紧凑格式。

### 3.2 009 · 数据库候补（M3）

```sql
USE ticket_cloud;
SET SESSION time_zone = '+00:00';

CREATE TABLE ticket_waitlist (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '候补编号',
  user_id BIGINT NOT NULL COMMENT '申请人',
  session_id BIGINT NOT NULL COMMENT '申请场次',
  zone_code VARCHAR(32) NOT NULL COMMENT '场次布局中的区域编码',
  need_count TINYINT UNSIGNED NOT NULL COMMENT '请求连续座位数',
  status VARCHAR(24) COLLATE utf8mb4_0900_as_cs NOT NULL DEFAULT 'WAITING' COMMENT '候补状态',
  terminal_reason VARCHAR(32) NULL COMMENT '终止原因',
  fulfilled_order_id BIGINT NULL COMMENT '兑现生成的待支付订单',
  request_key VARCHAR(64) COLLATE utf8mb4_bin NOT NULL COMMENT '规范化幂等键',
  request_hash CHAR(64) COLLATE utf8mb4_bin NOT NULL COMMENT '请求 SHA-256 摘要',
  expire_time DATETIME(6) NOT NULL COMMENT '申请截止 UTC',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '申请时间 UTC',
  updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
    ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '更新时间 UTC',
  PRIMARY KEY (id),
  UNIQUE KEY uk_waitlist_request (user_id, request_key),
  UNIQUE KEY uk_waitlist_order (fulfilled_order_id),
  KEY idx_waitlist_active_user (user_id, session_id, zone_code, status),
  KEY idx_waitlist_match (session_id, status, created_at, id),
  KEY idx_waitlist_expiry (status, expire_time, id),
  CONSTRAINT fk_waitlist_user FOREIGN KEY (user_id) REFERENCES app_user(id),
  CONSTRAINT fk_waitlist_session FOREIGN KEY (session_id) REFERENCES ticket_session(id),
  CONSTRAINT fk_waitlist_order FOREIGN KEY (fulfilled_order_id) REFERENCES ticket_order(id),
  CONSTRAINT ck_waitlist_count CHECK (need_count BETWEEN 1 AND 2),
  CONSTRAINT ck_waitlist_zone CHECK (CHAR_LENGTH(TRIM(zone_code)) > 0),
  CONSTRAINT ck_waitlist_status CHECK (status IN ('WAITING','FULFILLED','CANCELLED','EXPIRED','LIMIT_REJECTED')),
  CONSTRAINT ck_waitlist_order CHECK ((status = 'FULFILLED') = (fulfilled_order_id IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据库候补申请';
```

场次锁内按 idx_waitlist_active_user 检查同用户、同场、同区最多一条 WAITING。申请归属和兑现订单的场次在事务内复核。兑现索引允许多个 NULL，已兑现订单最多关联一条候补。匹配索引按创建时间、ID 游标取候选，过期索引按截止时间批查。

### 3.3 010 · 可靠事件 outbox（M3）

```sql
USE ticket_cloud;
SET SESSION time_zone = '+00:00';

CREATE TABLE event_outbox (
  id BIGINT NOT NULL AUTO_INCREMENT COMMENT '发布扫描顺序',
  event_id CHAR(36) COLLATE utf8mb4_bin NOT NULL COMMENT '事件 UUID',
  event_type VARCHAR(32) COLLATE utf8mb4_0900_as_cs NOT NULL COMMENT '业务任务类型',
  schema_version SMALLINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '载荷版本',
  payload JSON NOT NULL COMMENT '任务载荷',
  status VARCHAR(16) COLLATE utf8mb4_0900_as_cs NOT NULL DEFAULT 'PENDING' COMMENT '发布状态',
  attempt_count INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '已记录失败次数',
  next_attempt_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '最早可发布时间 UTC',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间 UTC',
  sent_at DATETIME(6) NULL COMMENT '收到 Broker 确认的时间 UTC',
  last_error VARCHAR(512) NULL COMMENT '脱敏的最近失败摘要',
  PRIMARY KEY (id),
  UNIQUE KEY uk_outbox_event (event_id),
  KEY idx_outbox_due (status,next_attempt_at,id),
  CONSTRAINT ck_outbox_type CHECK (event_type IN ('ORDER_EXPIRY_DUE','WAITLIST_WAKEUP')),
  CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING','SENT','FAILED')),
  CONSTRAINT ck_outbox_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='等待发布的可靠业务任务';
```

发布器按状态、最早重试时间和 ID 批量读取，单实例运行。业务与 outbox 同事务提交，Broker 确认后记录 SENT 和 sent_at。失败更新 attempt_count、next_attempt_at 和 last_error，达到重试上限转 FAILED。FAILED 留存供诊断，重放复用 eventId。清理 SENT 按保留期小批执行，保留期在部署评审确定。

## 4. Redis 与消息

| Key | 内容 | 生命周期 |
|---|---|---|
| ticket:v1:session:{id}:layout:{version} | JSON。按 offset 排列的座位 ID、区、排、段、位置、显示座号和价格 | 建议初始 24 小时，发布布局冻结，版本升级或重建替换 |
| ticket:v1:session:{id}:availability:{version} | 单个值保存 version、seatCount、asOf 和 Base64 位图，整体 SET 加 TTL | 建议初始 3 秒，库存提交后删除；TTL 限制失效失败与重建竞争的陈旧窗口 |

offset 0 对应首字节最低位，1 表示数据库快照中 AVAILABLE，尾部填 0。公开性在读缓存前校验。缺失、版本不符或 Redis 超时走受控回源，整场使用一条查询构建快照。缓存 TTL 为初始设计参数，按压测调整。座位图是展示数据，下单在 MySQL 锁下复查。

| Topic | Tag | 类型 | 载荷 |
|---|---|---|---|
| ticket-order-expiry-v1 | ORDER_EXPIRY_DUE | 定时/延迟（RocketMQ 5.x 原生绝对时间戳投递） | eventId、schemaVersion、orderId、绝对 expiresAt |
| ticket-waitlist-v1 | WAITLIST_WAKEUP | 普通 | eventId、schemaVersion、sessionId |

事件 ID 与版本由 outbox 列生成信封。基于 RocketMQ 5.x 原生毫秒级定时消息能力，到期事件按原绝对截止时间戳（`expiresAt`）投递；若发布时已经到期，则发送即时消息或交由数据库扫描立即补查。消费成功提交后确认，重复投递用订单、候补终态吸收。Topic 名是目标约定，创建与投递选项按接入阶段锁定的 RocketMQ 5.x 版本验证。

## 5. 迁移验收与应用回退

1. 备份并在独立测试库恢复，记录关键表行数和版本。运行 SQL 后用 SHOW CREATE TABLE、SHOW INDEX 核对元数据。
2. 对关单扫描、座位按订单更新、候补匹配和 outbox 轮询运行 EXPLAIN。用真实 MySQL 验证幂等键重复、非法状态、缺失外键和候补重复兑现约束。
3. 查询紧凑布局的 offset 完整性及订单明细对账。任何异常在开启相关功能前记录并处理。

```sql
SELECT session_id, COUNT(*) AS seat_count, MIN(seat_offset) AS first_offset,
       MAX(seat_offset) AS last_offset
FROM ticket_session_seat
GROUP BY session_id
HAVING MIN(seat_offset) <> 0 OR MAX(seat_offset) <> COUNT(*) - 1;

SELECT o.id, o.seat_count, COUNT(i.id) AS actual_count
FROM ticket_order o
LEFT JOIN ticket_order_item i ON i.order_id = o.id
GROUP BY o.id, o.seat_count, o.total_amount
HAVING COUNT(i.id) <> o.seat_count OR COALESCE(SUM(i.deal_price), 0) <> o.total_amount;
```

上线先迁移再启用应用入口。回退应用时保留新增表及已提交事件，先停止新功能的入口和发布器，再按既定版本恢复运行。MySQL DDL 隐式提交，迁移执行记录按语句核对。只有确认无代码依赖及无待处理数据时，才另行评审下线索引或归档表。
