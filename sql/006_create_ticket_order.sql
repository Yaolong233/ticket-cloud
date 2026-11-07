USE ticket_cloud;

SET time_zone = '+00:00';

CREATE TABLE ticket_order (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '订单ID',
    user_id BIGINT NOT NULL COMMENT '下单用户ID',
    session_id BIGINT NOT NULL COMMENT '所属场次ID',

    status VARCHAR(32) COLLATE utf8mb4_0900_as_cs
        NOT NULL DEFAULT 'PENDING_PAYMENT'
        COMMENT 'PENDING_PAYMENT, PAID, CANCELLED, EXPIRED',
    seat_count INT NOT NULL COMMENT '本单座位数量',
    total_amount DECIMAL(12,2) NOT NULL COMMENT '订单总金额',
    expire_time DATETIME(6) NOT NULL COMMENT '支付截止时间（UTC）',
    paid_at DATETIME(6) NULL COMMENT '实际支付时间',
    closed_at DATETIME(6) NULL COMMENT '取消或过期关闭时间',

    idempotency_key VARCHAR(64) COLLATE utf8mb4_bin
        NOT NULL COMMENT '幂等键，同一用户同一次购买请求唯一',
    request_hash CHAR(64) COLLATE utf8mb4_bin
        NOT NULL COMMENT '规范化请求的SHA-256十六进制摘要',

    show_title VARCHAR(200) NOT NULL COMMENT '下单时的演出名称快照',
    venue_name VARCHAR(200) NOT NULL COMMENT '下单时的场馆名称快照',
    session_start_time DATETIME(6) NOT NULL COMMENT '下单时的开演时间快照',

    created_at DATETIME(6) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
    updated_at DATETIME(6) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '最后修改时间',

    PRIMARY KEY (id),
    UNIQUE KEY uk_order_user_idempotency (user_id, idempotency_key),
    KEY idx_order_user_created (user_id, created_at, id),
    KEY idx_order_status_expire (status, expire_time, id),

    CONSTRAINT fk_order_user
        FOREIGN KEY (user_id) REFERENCES app_user (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_order_session
        FOREIGN KEY (session_id) REFERENCES ticket_session (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,

    CONSTRAINT ck_order_status
        CHECK (status IN ('PENDING_PAYMENT', 'PAID', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT ck_order_seat_count
        CHECK (seat_count BETWEEN 1 AND 4),
    CONSTRAINT ck_order_total_amount
        CHECK (total_amount > 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '票务订单表';
