# Ticket Cloud · 部署与运维恢复手册（M1 ~ M3）

本文档覆盖 **M1 ~ M3 全量里程碑（TASK-12 ~ TASK-25）** 的容器化部署、数据库 `001~010` 迁移、备份恢复、数据对账、冒烟验收、Outbox 失败事件重放以及应用版本回退操作。

---

## 1. 首次部署与启动

### 1.1 准备环境变量与 TLS 证书

```bash
cd deploy
cp env.example .env
# 编辑 .env，替换 MYSQL_ROOT_PASSWORD、MYSQL_PASSWORD、TICKET_DB_PASSWORD 为强口令

mkdir -p certs
# 本地或测试环境可生成自签证书；生产环境请替换为 CA 签发的 server.crt / server.key
openssl req -x509 -nodes -days 365 -newkey rsa:2048 \
  -keyout certs/server.key \
  -out certs/server.crt \
  -subj "/CN=localhost"
```

### 1.2 启动服务编排

```bash
cd deploy
docker compose --env-file .env up -d --build
```

空数据卷启动时，MySQL 8.4 会按文件名顺序自动执行 `sql/001_create_ticket_show.sql` 至 `sql/010_create_event_outbox.sql` 完成全量建表与索引初始化。

### 1.3 检查服务健康状态

```bash
docker compose ps
docker compose logs -f app
curl -k https://localhost/api/v1/shows?page=1\&size=1
```

确认：
- `mysql`、`app`、`nginx` 均为 `healthy` / `running`；
- HTTP 80 自动 301 跳转至 HTTPS 443；
- 访问 `https://localhost/api/dev/shows/1` 返回 `404`（`prod` Profile 已关闭调试接口）。

---

## 2. 数据库迁移步骤

1. 升级前先在独立库完成备份与恢复演练（见 §3）。
2. 按版本号顺序执行新增 SQL 脚本（例如后续 M2/M3 的 `009_*.sql`、`010_*.sql`）：

```bash
docker exec -i ticket-cloud-mysql \
  mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" ticket_cloud < ../sql/008_trade_query_indexes.sql
```

3. 核对表结构与索引：

```bash
docker exec -i ticket-cloud-mysql \
  mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" ticket_cloud \
  -e "SHOW TABLES; SHOW INDEX FROM ticket_session_seat; SHOW INDEX FROM ticket_order;"
```

---

## 3. 备份与独立库恢复演练

### 3.1 逻辑备份（一致性快照）

```bash
mkdir -p backups
docker exec ticket-cloud-mysql \
  mysqldump -uroot -p"${MYSQL_ROOT_PASSWORD}" \
  --single-transaction --routines --triggers --set-gtid-purged=OFF \
  --databases ticket_cloud > backups/ticket_cloud_$(date +%Y%m%d_%H%M%S).sql
```

### 3.2 恢复到独立库验证

```bash
# 创建临时演练库并导入备份
docker exec -i ticket-cloud-mysql \
  mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" \
  -e "CREATE DATABASE IF NOT EXISTS ticket_cloud_restore DEFAULT CHARSET utf8mb4;"

sed 's/`ticket_cloud`/`ticket_cloud_restore`/g; s/USE ticket_cloud;/USE ticket_cloud_restore;/g' \
  backups/<备份文件名>.sql \
  | docker exec -i ticket-cloud-mysql \
    mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" ticket_cloud_restore

# 核对关键表行数
docker exec -i ticket-cloud-mysql \
  mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" ticket_cloud_restore \
  -e "SELECT 'app_user' AS tbl, COUNT(*) AS cnt FROM app_user
      UNION ALL SELECT 'ticket_show', COUNT(*) FROM ticket_show
      UNION ALL SELECT 'ticket_session', COUNT(*) FROM ticket_session
      UNION ALL SELECT 'ticket_session_seat', COUNT(*) FROM ticket_session_seat
      UNION ALL SELECT 'ticket_order', COUNT(*) FROM ticket_order;"
```

---

## 4. 核心数据对账 SQL

每次发版前后或故障恢复后，运行以下只读对账 SQL（均应返回 **0 行**）：

```sql
-- 1) 校验场次座位 seat_offset 从 0 连续排列（02_DATA_DESIGN.md §5）
SELECT session_id, COUNT(*) AS seat_count, MIN(seat_offset) AS first_offset,
       MAX(seat_offset) AS last_offset
FROM ticket_session_seat
GROUP BY session_id
HAVING MIN(seat_offset) <> 0 OR MAX(seat_offset) <> COUNT(*) - 1;

-- 2) 校验订单主表座位数、总金额与明细表完全一致（02_DATA_DESIGN.md §5）
SELECT o.id, o.seat_count, COUNT(i.id) AS actual_count
FROM ticket_order o
LEFT JOIN ticket_order_item i ON i.order_id = o.id
GROUP BY o.id, o.seat_count, o.total_amount
HAVING COUNT(i.id) <> o.seat_count OR COALESCE(SUM(i.deal_price), 0) <> o.total_amount;

-- 3) 校验无孤儿锁座/已售座（座位状态与所属订单状态一致）
SELECT s.id AS seat_id, s.status AS seat_status, o.id AS order_id, o.status AS order_status
FROM ticket_session_seat s
LEFT JOIN ticket_order o ON o.id = s.current_order_id
WHERE (s.status = 'HELD' AND (o.id IS NULL OR o.status <> 'PENDING_PAYMENT'))
   OR (s.status = 'SOLD' AND (o.id IS NULL OR o.status <> 'PAID'));

-- 4) 校验用户额度表与实际待支付/已支付座位数一致
SELECT q.user_id, q.session_id, q.held_count, q.paid_count
FROM ticket_user_quota q
WHERE q.held_count <> COALESCE((
    SELECT SUM(o.seat_count) FROM ticket_order o
    WHERE o.user_id = q.user_id AND o.session_id = q.session_id AND o.status = 'PENDING_PAYMENT'
), 0)
   OR q.paid_count <> COALESCE((
    SELECT SUM(o.seat_count) FROM ticket_order o
    WHERE o.user_id = q.user_id AND o.session_id = q.session_id AND o.status = 'PAID'
), 0);

-- 5) 校验候补兑现记录必有关联订单且处于合法状态（M3）
SELECT w.id AS waitlist_id, w.status, w.fulfilled_order_id, o.id AS actual_order_id
FROM ticket_waitlist w
LEFT JOIN ticket_order o ON o.id = w.fulfilled_order_id
WHERE (w.status = 'FULFILLED' AND (w.fulfilled_order_id IS NULL OR o.id IS NULL))
   OR (w.status <> 'FULFILLED' AND w.fulfilled_order_id IS NOT NULL);

-- 6) 检查是否存在长时间积压的 PENDING 或 FAILED Outbox 事件（M3）
SELECT id, event_id, event_type, status, attempt_count, next_attempt_at
FROM event_outbox
WHERE status = 'FAILED'
   OR (status = 'PENDING' AND created_at < UTC_TIMESTAMP(6) - INTERVAL 5 MINUTE);
```

---

## 5. M1 全链路冒烟验收清单

1. **初始化管理员账号**：通过 `POST /api/v1/auth/register` 注册后，在数据库将其 `role` 更新为 `'ADMIN'`。
2. **管理端发布**：登录 `https://<host>/admin.html`，依次执行创建演出 → 创建草稿场次 → 初始化座位 → 发布场次。
3. **用户端交易**：打开 `https://<host>/`，注册普通用户 → 登录 → 选座下单 → 模拟支付（验证座位变 `SOLD`），另下一单测试取消订单与超时自动关单（验证座位释放回 `AVAILABLE`）。
4. **安全与生产策略核验**：
   - 未登录调用写接口返回 `401 AUTH_REQUIRED`；普通用户访问 `/api/v1/admin/**` 返回 `403 ADMIN_REQUIRED`；
   - 访问任意 `/api/dev/**` 返回 `404`；
   - `Set-Cookie` 包含 `HttpOnly; Secure; SameSite=Lax`。

---

## 6. 应用版本回退流程

当新版本冒烟失败或线上异常时，**优先回退应用镜像，保留兼容的新增表和已提交数据**（切勿盲目 `DROP TABLE`）：

```bash
cd deploy
# 1. 将 .env 中的 APP_IMAGE_TAG 修改为上一个已验证通过的版本标签（例如 m1-prev）
# 2. 重建并拉起旧版本应用容器（不重置 mysql_data 卷）
docker compose --env-file .env up -d --no-build app

# 3. 核验健康状态与日志
docker compose ps
docker compose logs --tail=100 app
```

回退完成后重新执行 §4 数据对账 SQL，确认交易不变量完好。

---

## 7. M3 Outbox 失败事件排查与手工重放（TASK-24）

当 RocketMQ 长时间不可用导致 `event_outbox` 记录超过最大重试次数进入 `FAILED` 状态时，待 Broker 恢复后执行以下 SQL 将目标事件重置为 `PENDING`（复用原 `event_id`，消费端天然幂等）：

```sql
-- 1) 查看失败事件摘要
SELECT id, event_id, event_type, attempt_count, last_error, created_at
FROM event_outbox
WHERE status = 'FAILED'
ORDER BY id ASC
LIMIT 50;

-- 2) 重放指定失败事件（交由补偿发布器重新投递）
UPDATE event_outbox
SET status = 'PENDING', attempt_count = 0, next_attempt_at = UTC_TIMESTAMP(6), last_error = NULL
WHERE status = 'FAILED' AND id = <目标事件ID>;
```

