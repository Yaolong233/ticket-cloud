USE ticket_cloud;
SET SESSION time_zone = '+00:00';

CREATE TABLE IF NOT EXISTS ticket_waitlist (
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
