# 03 · Ticket-Core v1 接口契约

基线为 main / 27c925d。架构见 [01](01_ARCHITECTURE.md)，存储见 [02](02_DATA_DESIGN.md)，业务事务见 [04](04_DETAILED_DESIGN.md)。✅ 为现有入口，🚧 为现有入口待扩展，⬜ 为待开发，↘ 为现有开发入口待退役。

## 1. 通用协议

- 公共读允许匿名。登录接口由 Spring Security 处理并建立会话。后续请求发送会话 Cookie；包括注册、登录、退出在内的写请求带 CSRF 响应提供的请求头。登录和退出后重新获取令牌。
- JSON 请求使用 application/json，登录使用 application/x-www-form-urlencoded。ID 是十进制正整数字符串，范围为 Java Long。当前路径由 Spring 绑定为 Long，统一正数检查是目标约定。金额响应为十进制字符串，时间为 UTC ISO 8601。
- 分页默认 page=1、size=20，size 上限 100。返回 items、page、size、total。排序相同的记录用主键打破平局。
- 每个端点的错误条目给出 HTTP 状态及目标业务码。基线代码使用状态码、空响应或 Spring 默认错误体。目标错误格式如下。任一接口还可能统一返回 500 INTERNAL_ERROR，启用限流及依赖降级后分别使用 429 RATE_LIMITED、503 TEMPORARILY_UNAVAILABLE。服务端不得回传堆栈或 SQL。

```json
{"error":{"code":"ORDER_NOT_FOUND","message":"订单不存在"},"requestId":"7b9120"}
```

### 1.1 模块间调用

| 调用 | 输入和约束 | 结果 |
|---|---|---|
| web → application | 已认证 userId、目标 ID、已解析请求和幂等键 | 业务结果或类型化异常。Controller 负责 HTTP 转换 |
| application → 模块 Service | 主键、已校验状态、数据库时间和预期行数 | 条件更新核对行数；不符时异常退出外层事务 |
| 定时器、消费者 → application | 业务 ID、任务类型；事件版本已校验 | 已处理、无需处理或可重试失败。消费确认在提交后 |
| 页面 → 座位查询 | 场次和格式 | 布局及快照。下单重新核验占用，不以快照授予资格 |

## 2. 端点

### API-01 · GET /api/v1/auth/csrf

✅ 已实现。鉴权为公开。

请求参数为空。

成功响应 200。

```json
{"headerName": "X-CSRF-TOKEN", "parameterName": "_csrf", "token": "示例令牌"}
```

错误码 通用错误见 §1。

### API-02 · POST /api/v1/auth/register

✅ 已实现。鉴权为公开。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| username | JSON | 字符串 | 是 | 字母、数字或下划线，3～50 |
| password | JSON | 字符串 | 是 | 8～64 字符 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201。

```json
{"id": "7", "username": "demo_user", "role": "USER"}
```

错误码 `400 INVALID_ARGUMENT`、`409 USERNAME_TAKEN`、`403 CSRF_INVALID`。

### API-03 · POST /api/v1/auth/login

✅ 已实现。鉴权为公开。成功时建立会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| username | 表单 | 字符串 | 是 | 已注册用户名 |
| password | 表单 | 字符串 | 是 | 有效凭据 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 200。响应体为空。

错误码 `401 BAD_CREDENTIALS`、`403 CSRF_INVALID`。

### API-04 · POST /api/v1/auth/logout

✅ 已实现。鉴权为公开。过滤器清除会话身份。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 204。响应体为空。

错误码 `403 CSRF_INVALID`。

### API-05 · GET /api/v1/auth/me

✅ 已实现。鉴权为会话登录。

请求参数为空。

成功响应 200。

```json
{"id": "7", "username": "demo_user", "role": "USER"}
```

错误码 `401 AUTH_REQUIRED`。

### API-06 · GET /api/v1/shows

⬜ 待开发。鉴权为公开。只列至少有一个 PUBLISHED 或 STOPPED 场次的演出。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| page | 查询 | 整数 | 否 | 从 1 开始，默认 1 |
| size | 查询 | 整数 | 否 | 1～100，默认 20 |

成功响应 200。

```json
{"items": [{"id": "1", "title": "星河音乐会", "description": "晚场演出", "posterUrl": null}], "page": 1, "size": 20, "total": 1}
```

错误码 `400 INVALID_ARGUMENT`。

### API-07 · GET /api/v1/shows/{id}

✅ 已实现。鉴权为公开。当前按演出 ID 直接查询；目标统一为 API-06 的可见性。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |

成功响应 200。

```json
{"id": "1", "title": "星河音乐会", "description": "晚场演出", "posterUrl": null}
```

错误码 `400 INVALID_ARGUMENT`、`404 SHOW_NOT_FOUND`。

### API-08 · GET /api/v1/shows/{id}/sessions

✅ 已实现。鉴权为公开。仅 PUBLISHED 或 STOPPED；存在但无可见场次返回空数组。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |

成功响应 200。

```json
[{"id": "2", "showId": "1", "venueName": "大厅", "startTime": "2026-12-01T12:00:00Z", "saleStartTime": "2026-11-21T00:00:00Z", "saleEndTime": "2026-12-01T10:00:00Z", "status": "PUBLISHED", "maxBuyLimit": 4}]
```

错误码 `400 INVALID_ARGUMENT`、`404 SHOW_NOT_FOUND`。

### API-09 · GET /api/v1/sessions/{id}/seats

🚧 已实现普通 JSON，待扩展。鉴权为公开。现有响应为数组。紧凑格式见下文。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| format | 查询 | 字符串 | 否 | 目标 json 或 compact，默认 json |

成功响应 200。

```json
[{"id": "51", "sessionId": "2", "zoneCode": "A", "zoneName": "前区", "rowNo": 1, "seatLabel": "1", "segmentNo": 1, "positionNo": 1, "seatOffset": 0, "price": "99.50", "status": "AVAILABLE"}]
```

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`。

紧凑响应含完整冻结布局及只表示可售性的位图。例中单座可售，对应首字节 0x01。老客户端继续读数组。

```json
{"layoutVersion":1,"seatCount":1,"asOf":"2026-11-21T12:00:00Z","availability":"AQ==","layout":[{"id":"51","zoneCode":"A","zoneName":"前区","rowNo":1,"segmentNo":1,"positionNo":1,"seatOffset":0,"seatLabel":"1","price":"99.50"}]}
```

### API-10 · POST /api/v1/orders

🚧 已实现手选，待扩展。鉴权为会话登录。基线须传 seatIds。目标 seatIds 与 autoSelect 二选一。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| Idempotency-Key | 请求头 | 字符串 | 是 | 标准 UUID，大小写归一 |
| sessionId | JSON | 字符串 | 是 | 正整数 ID |
| seatIds | JSON | 字符串数组 | 条件必填 | 手选 1～4 个不同座位 ID |
| autoSelect.zoneCode | JSON | 字符串 | 自动模式必填 | 非空，最多 32；入参统一 `trim().toUpperCase(Locale.ROOT)` 归一 |
| autoSelect.count | JSON | 整数 | 自动模式必填 | 1～4 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201 新建；200 相同请求重试。

```json
{"id": "42", "sessionId": "2", "status": "PENDING_PAYMENT", "seatCount": 1, "totalAmount": "99.50", "expireTime": "2026-11-21T12:15:00Z", "showTitle": "星河音乐会", "venueName": "大厅", "sessionStartTime": "2026-12-01T12:00:00Z"}
```

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 IDEMPOTENCY_CONFLICT`、`409 SALE_UNAVAILABLE`、`409 SEAT_UNAVAILABLE`、`409 QUOTA_EXCEEDED`、`401 AUTH_REQUIRED`、`403 CSRF_INVALID`。

### API-11 · GET /api/v1/orders/{id}

✅ 已实现。鉴权为会话登录。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |

成功响应 200。

```json
{"id": "42", "sessionId": "2", "status": "PENDING_PAYMENT", "seatCount": 1, "totalAmount": "99.50", "expireTime": "2026-11-21T12:15:00Z", "showTitle": "星河音乐会", "venueName": "大厅", "sessionStartTime": "2026-12-01T12:00:00Z"}
```

错误码 `400 INVALID_ARGUMENT`、`404 ORDER_NOT_FOUND`、`401 AUTH_REQUIRED`。

### API-12 · GET /api/v1/orders

⬜ 待开发。鉴权为会话登录。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| page | 查询 | 整数 | 否 | 从 1 开始，默认 1 |
| size | 查询 | 整数 | 否 | 1～100，默认 20 |

成功响应 200。

```json
{"items": [{"id": "42", "sessionId": "2", "status": "PENDING_PAYMENT", "seatCount": 1, "totalAmount": "99.50", "expireTime": "2026-11-21T12:15:00Z", "showTitle": "星河音乐会", "venueName": "大厅", "sessionStartTime": "2026-12-01T12:00:00Z"}], "page": 1, "size": 20, "total": 1}
```

错误码 `400 INVALID_ARGUMENT`、`401 AUTH_REQUIRED`。

### API-13 · POST /api/v1/orders/{id}/cancel

✅ 已实现。鉴权为会话登录。已到期时响应状态可为 EXPIRED。已关闭重试返回原关闭状态。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 200。

```json
{"id": "42", "sessionId": "2", "status": "CANCELLED", "seatCount": 1, "totalAmount": "99.50", "expireTime": "2026-11-21T12:15:00Z", "showTitle": "星河音乐会", "venueName": "大厅", "sessionStartTime": "2026-12-01T12:00:00Z"}
```

错误码 `400 INVALID_ARGUMENT`、`404 ORDER_NOT_FOUND`、`409 STATE_CONFLICT`、`401 AUTH_REQUIRED`、`403 CSRF_INVALID`。

### API-14 · POST /api/v1/orders/{id}/mock-payment

⬜ 待开发。鉴权为会话登录。已支付返回已有订单。截止到达时先提交 EXPIRED 和释放，再返回 ORDER_EXPIRED。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 200。

```json
{"id": "42", "sessionId": "2", "status": "PAID", "seatCount": 1, "totalAmount": "99.50", "expireTime": "2026-11-21T12:15:00Z", "showTitle": "星河音乐会", "venueName": "大厅", "sessionStartTime": "2026-12-01T12:00:00Z"}
```

错误码 `400 INVALID_ARGUMENT`、`404 ORDER_NOT_FOUND`、`409 ORDER_EXPIRED`、`409 STATE_CONFLICT`、`401 AUTH_REQUIRED`、`403 CSRF_INVALID`。

### API-15 · POST /api/v1/admin/shows

⬜ 待开发。鉴权为ADMIN 会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| title | JSON | 字符串 | 是 | 非空，最多 200 字符 |
| description | JSON | 字符串 | 否 | 可空，按 TEXT 容量校验 |
| posterUrl | JSON | 字符串 | 否 | 可空，最多 1024 字符 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201。

```json
{"id": "1", "title": "星河音乐会", "description": "晚场演出", "posterUrl": null}
```

错误码 `400 INVALID_ARGUMENT`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-16 · PATCH /api/v1/admin/shows/{id}

⬜ 待开发。鉴权为ADMIN 会话。PATCH 至少提供一个字段，时间校验基于合并后的值。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| title | JSON | 字符串 | 否 | 非空，最多 200 字符 |
| description | JSON | 字符串 | 否 | 可空，按 TEXT 容量校验 |
| posterUrl | JSON | 字符串 | 否 | 可空，最多 1024 字符 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 200。

```json
{"id": "1", "title": "星河音乐会", "description": "晚场演出", "posterUrl": null}
```

错误码 `400 INVALID_ARGUMENT`、`404 SHOW_NOT_FOUND`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-17 · POST /api/v1/admin/shows/{id}/sessions

⬜ 待开发。鉴权为ADMIN 会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| venueName | JSON | 字符串 | 是 | 非空，最多 200 字符 |
| startTime | JSON | 时间字符串 | 是 | 开演时间 |
| saleStartTime | JSON | 时间字符串 | 是 | 早于 saleEndTime |
| saleEndTime | JSON | 时间字符串 | 是 | 不晚于 startTime |
| maxBuyLimit | JSON | 整数 | 是 | 正整数 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201。

```json
{"id": "2", "showId": "1", "venueName": "大厅", "startTime": "2026-12-01T12:00:00Z", "saleStartTime": "2026-11-21T00:00:00Z", "saleEndTime": "2026-12-01T10:00:00Z", "status": "DRAFT", "maxBuyLimit": 4}
```

错误码 `400 INVALID_ARGUMENT`、`404 SHOW_NOT_FOUND`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-18 · PATCH /api/v1/admin/sessions/{id}

⬜ 待开发。鉴权为ADMIN 会话。PATCH 至少提供一个字段，时间校验基于合并后的值。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| venueName | JSON | 字符串 | 否 | 非空，最多 200 字符 |
| startTime | JSON | 时间字符串 | 否 | 开演时间 |
| saleStartTime | JSON | 时间字符串 | 否 | 早于 saleEndTime |
| saleEndTime | JSON | 时间字符串 | 否 | 不晚于 startTime |
| maxBuyLimit | JSON | 整数 | 否 | 正整数 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 200。

```json
{"id": "2", "showId": "1", "venueName": "大厅", "startTime": "2026-12-01T12:00:00Z", "saleStartTime": "2026-11-21T00:00:00Z", "saleEndTime": "2026-12-01T10:00:00Z", "status": "DRAFT", "maxBuyLimit": 4}
```

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 STATE_CONFLICT`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-19 · POST /api/v1/admin/sessions/{id}/seats

⬜ 待开发。鉴权为ADMIN 会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| seats | JSON | 对象数组 | 是 | 非空，无空元素 |
| seats[].zoneCode | JSON | 字符串 | 是 | 非空，最多 32；落库前统一 `trim().toUpperCase(Locale.ROOT)` 归一 |
| seats[].zoneName | JSON | 字符串 | 是 | 非空，最多 100 |
| seats[].rowNo | JSON | 整数 | 是 | 大于 0 |
| seats[].seatLabel | JSON | 字符串 | 是 | 非空，最多 32 |
| seats[].segmentNo | JSON | 整数 | 是 | 大于 0 |
| seats[].positionNo | JSON | 整数 | 是 | 大于 0 |
| seats[].price | JSON | 数字 | 是 | 0.01～999999.99，最多两位小数 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201。

```json
{"seatCount": 1}
```

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 STATE_CONFLICT`、`409 LAYOUT_CONFLICT`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-20 · POST /api/v1/admin/sessions/{id}/publish

✅ 已实现。鉴权为ADMIN 会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 204。响应体为空。

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 STATE_CONFLICT`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-21 · POST /api/v1/admin/sessions/{id}/stop-sale

✅ 已实现。鉴权为ADMIN 会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 204。响应体为空。

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 STATE_CONFLICT`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-22 · GET /api/v1/admin/orders

⬜ 待开发。鉴权为ADMIN 会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| page | 查询 | 整数 | 否 | 从 1 开始，默认 1 |
| size | 查询 | 整数 | 否 | 1～100，默认 20 |
| sessionId | 查询 | 字符串 | 否 | 正整数 ID |
| status | 查询 | 字符串 | 否 | 订单状态枚举 |

成功响应 200。

```json
{"items": [{"id": "42", "sessionId": "2", "status": "PENDING_PAYMENT", "seatCount": 1, "totalAmount": "99.50", "expireTime": "2026-11-21T12:15:00Z", "showTitle": "星河音乐会", "venueName": "大厅", "sessionStartTime": "2026-12-01T12:00:00Z", "userId": "7"}], "page": 1, "size": 20, "total": 1}
```

错误码 `400 INVALID_ARGUMENT`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`。

### API-23 · POST /api/v1/admin/sessions/{id}/preheat

⬜ 待开发。鉴权为ADMIN 会话。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 200。

```json
{"sessionId": "2", "layoutVersion": 1, "seatCount": 1}
```

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 STATE_CONFLICT`、`503 CACHE_UNAVAILABLE`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-24 · POST /api/v1/waitlists

⬜ 待开发。鉴权为会话登录。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| Idempotency-Key | 请求头 | 字符串 | 是 | 标准 UUID，大小写归一 |
| sessionId | JSON | 字符串 | 是 | 正整数 ID |
| zoneCode | JSON | 字符串 | 是 | 场次内有效区域，最多 32；入参统一 `trim().toUpperCase(Locale.ROOT)` 归一 |
| needCount | JSON | 整数 | 是 | 1～2 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201 新建；200 幂等重试。

```json
{"id": "9", "sessionId": "2", "zoneCode": "A", "needCount": 2, "status": "WAITING", "terminalReason": null, "fulfilledOrderId": null, "expireTime": "2026-12-01T10:00:00Z", "createdAt": "2026-11-21T12:00:00Z"}
```

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 IDEMPOTENCY_CONFLICT`、`409 WAITLIST_ALREADY_ACTIVE`、`409 SALE_UNAVAILABLE`、`401 AUTH_REQUIRED`、`403 CSRF_INVALID`。

### API-25 · GET /api/v1/waitlists

⬜ 待开发。鉴权为会话登录。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| page | 查询 | 整数 | 否 | 从 1 开始，默认 1 |
| size | 查询 | 整数 | 否 | 1～100，默认 20 |

成功响应 200。

```json
{"items": [{"id": "9", "sessionId": "2", "zoneCode": "A", "needCount": 2, "status": "WAITING", "terminalReason": null, "fulfilledOrderId": null, "expireTime": "2026-12-01T10:00:00Z", "createdAt": "2026-11-21T12:00:00Z"}], "page": 1, "size": 20, "total": 1}
```

错误码 `400 INVALID_ARGUMENT`、`401 AUTH_REQUIRED`。

### API-26 · POST /api/v1/waitlists/{id}/cancel

⬜ 待开发。鉴权为会话登录。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 200。

```json
{"id": "9", "sessionId": "2", "zoneCode": "A", "needCount": 2, "status": "CANCELLED", "terminalReason": "USER_CANCELLED", "fulfilledOrderId": null, "expireTime": "2026-12-01T10:00:00Z", "createdAt": "2026-11-21T12:00:00Z"}
```

错误码 `400 INVALID_ARGUMENT`、`404 WAITLIST_NOT_FOUND`、`409 STATE_CONFLICT`、`401 AUTH_REQUIRED`、`403 CSRF_INVALID`。

### API-27 · GET /api/dev/shows/{id}

↘ 已实现，生产计划退役。鉴权为ADMIN 会话。调试入口，生产关闭后返回 404。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |

成功响应 200。

```json
{"id": "1", "title": "星河音乐会", "description": "晚场演出", "posterUrl": null}
```

错误码 `404 SHOW_NOT_FOUND`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`。

### API-28 · GET /api/dev/shows/{id}/sessions

↘ 已实现，生产计划退役。鉴权为ADMIN 会话。调试入口，生产关闭后返回 404。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |

成功响应 200。

```json
[{"id": "2", "showId": "1", "venueName": "大厅", "startTime": "2026-12-01T12:00:00Z", "saleStartTime": "2026-11-21T00:00:00Z", "saleEndTime": "2026-12-01T10:00:00Z", "status": "DRAFT", "maxBuyLimit": 4}]
```

错误码 `404 SHOW_NOT_FOUND`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`。

### API-29 · POST /api/dev/shows

↘ 已实现，生产计划退役。鉴权为ADMIN 会话。调试入口，生产关闭后返回 404。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| title | JSON | 字符串 | 是 | 非空，最多 200 字符 |
| description | JSON | 字符串 | 否 | 可空，按 TEXT 容量校验 |
| posterUrl | JSON | 字符串 | 否 | 可空，最多 1024 字符 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201。

```json
{"id": "1", "title": "星河音乐会", "description": "晚场演出", "posterUrl": null}
```

错误码 `400 INVALID_ARGUMENT`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-30 · POST /api/dev/shows/{id}/sessions

↘ 已实现，生产计划退役。鉴权为ADMIN 会话。调试入口，生产关闭后返回 404。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| venueName | JSON | 字符串 | 是 | 非空，最多 200 字符 |
| startTime | JSON | 时间字符串 | 是 | 开演时间 |
| saleStartTime | JSON | 时间字符串 | 是 | 早于 saleEndTime |
| saleEndTime | JSON | 时间字符串 | 是 | 不晚于 startTime |
| maxBuyLimit | JSON | 整数 | 是 | 正整数 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201。

```json
{"id": "2", "showId": "1", "venueName": "大厅", "startTime": "2026-12-01T12:00:00Z", "saleStartTime": "2026-11-21T00:00:00Z", "saleEndTime": "2026-12-01T10:00:00Z", "status": "DRAFT", "maxBuyLimit": 4}
```

错误码 `400 INVALID_ARGUMENT`、`404 SHOW_NOT_FOUND`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-31 · POST /api/dev/sessions/{id}/seats

↘ 已实现，生产计划退役。鉴权为ADMIN 会话。调试入口，生产关闭后返回 404。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |
| seats | JSON | 对象数组 | 是 | 非空，无空元素 |
| seats[].zoneCode | JSON | 字符串 | 是 | 非空，最多 32；落库前统一 `trim().toUpperCase(Locale.ROOT)` 归一 |
| seats[].zoneName | JSON | 字符串 | 是 | 非空，最多 100 |
| seats[].rowNo | JSON | 整数 | 是 | 大于 0 |
| seats[].seatLabel | JSON | 字符串 | 是 | 非空，最多 32 |
| seats[].segmentNo | JSON | 整数 | 是 | 大于 0 |
| seats[].positionNo | JSON | 整数 | 是 | 大于 0 |
| seats[].price | JSON | 数字 | 是 | 0.01～999999.99，最多两位小数 |
| CSRF 响应给出的 headerName | 请求头 | 字符串 | 是 | 本会话最新令牌 |

成功响应 201。

```json
{"seatCount": 1}
```

错误码 `400 INVALID_ARGUMENT`、`404 SESSION_NOT_FOUND`、`409 STATE_CONFLICT`、`400 DUPLICATE_SEAT_POSITION`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`、`403 CSRF_INVALID`。

### API-32 · GET /api/dev/sessions/{id}/seats

↘ 已实现，生产计划退役。鉴权为ADMIN 会话。调试入口，生产关闭后返回 404。

| 字段 | 位置 | 类型 | 必填 | 校验 |
|---|---|---|---|---|
| id | 路径 | 字符串 | 是 | 按接口表示演出、场次、订单或候补 ID |

成功响应 200。

```json
[{"id": "51", "sessionId": "2", "zoneCode": "A", "zoneName": "前区", "rowNo": 1, "seatLabel": "1", "segmentNo": 1, "positionNo": 1, "seatOffset": 0, "price": "99.50", "status": "AVAILABLE"}]
```

错误码 `404 SESSION_NOT_FOUND`、`401 AUTH_REQUIRED`、`403 ADMIN_REQUIRED`。

## 3. 现有实现索引

- API-01～05 对照 [AuthController](../src/main/java/com/example/ticketcloud/web/AuthController.java) 与 [SecurityConfig](../src/main/java/com/example/ticketcloud/identity/config/SecurityConfig.java)。
- 演出端点对照 [TicketShowController](../src/main/java/com/example/ticketcloud/web/TicketShowController.java)；座位和发布停售对照 [TicketSessionController](../src/main/java/com/example/ticketcloud/web/TicketSessionController.java)。
- 现有订单端点对照 [TicketOrderController](../src/main/java/com/example/ticketcloud/web/TicketOrderController.java)。支付时刻由数据库落盘，当前 TicketOrderResponse 不包含 paidAt。
