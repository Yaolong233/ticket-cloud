# Ticket Cloud · M2 容量压测与性能对照指南（TASK-17）

本目录提供针对 **10,000 座级场次** 的座位图高并发压测脚本 [seat-map-load.js](seat-map-load.js) 与同口径对照测试方法，覆盖 M2 全部三项核心高并发优化：
1. **紧凑座位图（BitMap 位图编码）+ Redis 双 Key 缓存**
2. **Sentinel 单体限流（429）与回源熔断降级（503）**
3. **Redis + Lua 热门场次原子预扣削峰**

---

## 1. 响应体积理论与实测口径（10,000 座场次）

| 格式 | 动态状态载荷大小 | 完整响应体约计 | 说明 |
|---|---|---|---|
| `format=json`（普通数组） | 每次全量回传 10,000 个含 `status` 对象 | **~2.0 MB** | 每次刷新全量序列化与网络传输 |
| `format=compact`（布局 + BitMap） | `availability` 原始字节 **1,250 B**（Base64 **1,668 B**） | 静态布局（24h 缓存）+ **1.63 KB** 动态位图 | 1 bit 表示 1 座（LSB-first），静态布局与动态可售彻底分离 |

---

## 2. 运行 k6 同口径压测

### 2.1 压测前预热目标场次（管理员会话）
```bash
# 通过管理后台 admin.html 点击“预热缓存与秒杀库存（API-23）”
# 或调用 POST /api/v1/admin/sessions/{sessionId}/preheat
```

### 2.2 对照组 A：普通 JSON 无缓存（或关闭缓存）
```bash
k6 run \
  -e BASE_URL=http://localhost:8080 \
  -e SESSION_ID=36 \
  -e FORMAT=json \
  -e VUS=50 \
  -e DURATION=30s \
  perf/seat-map-load.js
```

### 2.3 对照组 B：紧凑位图 + Redis 缓存命中
```bash
k6 run \
  -e BASE_URL=http://localhost:8080 \
  -e SESSION_ID=36 \
  -e FORMAT=compact \
  -e VUS=50 \
  -e DURATION=30s \
  perf/seat-map-load.js
```

### 2.4 对照组 C：触发 Sentinel 限流（429）与 Redis 宕机降级（503 / 受控回源）
1. **验证 Sentinel 限流**：调高 `VUS=200` 且 `-e SLEEP=0`，观察输出指标 `http_status_429` 增长且应用与 MySQL CPU 保持平稳（客户端收到统一 `429 RATE_LIMITED` 信封）。
2. **验证 Redis 故障降级**：停止本地 Redis 容器，继续运行对照组 B，确认：
   - 座位图查询自动通过单场/全局信号量受控回源 MySQL（超载返回 `503 TEMPORARILY_UNAVAILABLE`）；
   - 下单链路自动降级直连 MySQL 行锁强一致事务，交易不超卖、不报错中断。

---

## 3. 压测结果记录模板（本机实测后填入）

| 场景 | 并发 VUs | 响应体积 | QPS | P50 延迟 | P95 延迟 | P99 延迟 | 200 / 429 / 503 |
|---|---|---|---|---|---|---|---|
| `format=json`（直连 MySQL） | 50 | - | - | - | - | - | - |
| `format=compact`（Redis 命中） | 50 | - | - | - | - | - | - |
| `format=compact`（Sentinel 限流压测） | 200 | - | - | - | - | - | - |
| 50 并发抢同座（Redis + Lua 预扣） | 50 | - | - | - | - | - | 1 进 MySQL / 49 层拦截 |
