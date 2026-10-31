# 接口调试练习

## 1. 已实现的接口

### Hello 接口

- 请求方法：`GET`
- 请求地址：`http://localhost:8080/hello`
- 用途：检查应用是否能响应请求

## 2. 待实现的接口

**创建订单接口尚未实现。**

`create-order.json` 目前只是请求数据示例：

```json
{
  "sessionId": "101",
  "seatIds": ["501", "502"]
}
```

| 字段 | 类型 | 含义 |
|---|---|---|
| sessionId | 字符串 | 场次 ID |
| seatIds | 字符串数组 | 选择的座位 ID |

## 3. 练习清单

- [x] 创建 JSON 示例
- [x] 阅读 YAML 示例
- [ ] 使用 curl 调试接口

## 4. 相关文件

[查看下单请求示例](create-order.json)