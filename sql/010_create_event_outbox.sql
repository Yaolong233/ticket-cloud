USE ticket_cloud;
SET SESSION time_zone = '+00:00';

CREATE TABLE IF NOT EXISTS event_outbox (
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
  KEY idx_outbox_due (status, next_attempt_at, id),
  CONSTRAINT ck_outbox_type CHECK (event_type IN ('ORDER_EXPIRY_DUE','WAITLIST_WAKEUP')),
  CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING','SENT','FAILED')),
  CONSTRAINT ck_outbox_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='等待发布的可靠业务任务（供 Canal CDC binlog 监听与补偿发布器消费）';
