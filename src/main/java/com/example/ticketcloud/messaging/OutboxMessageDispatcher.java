package com.example.ticketcloud.messaging;

import com.example.ticketcloud.messaging.model.OutboxEvent;

/** Outbox 事件向外部消息中间件（如 RocketMQ 5.x）投递的抽象接口。 */
public interface OutboxMessageDispatcher {

    /** 将单条 Outbox 事件投递至目标 Broker；发送失败时抛出异常以触发退避重试。 */
    void dispatch(OutboxEvent event);
}
