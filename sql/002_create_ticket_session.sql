USE ticket_cloud;

SET time_zone = '+00:00';

CREATE TABLE ticket_session (
                                id BIGINT NOT NULL AUTO_INCREMENT COMMENT 'Session ID',
                                show_id BIGINT NOT NULL COMMENT 'Related show ID',
                                venue_name VARCHAR(200) NOT NULL COMMENT 'Venue name',

                                start_time DATETIME(6) NOT NULL COMMENT 'Performance start time',
                                sale_start_time DATETIME(6) NOT NULL COMMENT 'Ticket sale start time',
                                sale_end_time DATETIME(6) NOT NULL COMMENT 'Ticket sale end time',

                                status VARCHAR(16) COLLATE utf8mb4_0900_as_cs
                                    NOT NULL DEFAULT 'DRAFT'
                                    COMMENT 'DRAFT, PUBLISHED, STOPPED',

                                max_buy_limit INT NOT NULL DEFAULT 4
                                    COMMENT 'Maximum seats per user for this session',

                                created_at DATETIME(6) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6)
        COMMENT 'Creation time',

                                updated_at DATETIME(6) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6)
        COMMENT 'Last update time',

                                PRIMARY KEY (id),

                                KEY idx_session_show_start (show_id, start_time),

                                CONSTRAINT fk_session_show
                                    FOREIGN KEY (show_id)
                                        REFERENCES ticket_show (id)
                                        ON DELETE RESTRICT
                                        ON UPDATE RESTRICT,

                                CONSTRAINT ck_session_sale_window
                                    CHECK (
                                        sale_start_time < sale_end_time
                                            AND sale_end_time <= start_time
                                        ),

                                CONSTRAINT ck_session_status
                                    CHECK (status IN ('DRAFT', 'PUBLISHED', 'STOPPED')),

                                CONSTRAINT ck_session_buy_limit
                                    CHECK (max_buy_limit > 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = 'Show sessions';