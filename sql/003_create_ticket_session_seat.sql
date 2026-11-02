USE ticket_cloud;

SET time_zone = '+00:00';

CREATE TABLE ticket_session_seat (
                                     id BIGINT NOT NULL AUTO_INCREMENT,
                                     session_id BIGINT NOT NULL,

                                     zone_code VARCHAR(32) NOT NULL,
                                     zone_name VARCHAR(100) NOT NULL,
                                     row_no INT NOT NULL,
                                     seat_label VARCHAR(32) NOT NULL,
                                     segment_no INT NOT NULL,
                                     position_no INT NOT NULL,
                                     seat_offset INT NOT NULL,

                                     price DECIMAL(10, 2) NOT NULL,
                                     status VARCHAR(16) COLLATE utf8mb4_0900_as_cs
                                         NOT NULL DEFAULT 'AVAILABLE',
                                     current_order_id BIGINT NULL,
                                     hold_until DATETIME(6) NULL,

                                     PRIMARY KEY (id),

                                     UNIQUE (session_id, seat_offset),
                                     UNIQUE (
                                             session_id, zone_code, row_no, segment_no, position_no
                                         ),
                                     UNIQUE (session_id, zone_code, row_no, seat_label),

                                     CONSTRAINT fk_seat_session
                                         FOREIGN KEY (session_id)
                                             REFERENCES ticket_session(id)
                                             ON DELETE RESTRICT
                                             ON UPDATE RESTRICT,

                                     CONSTRAINT ck_seat_labels
                                         CHECK (
                                             CHAR_LENGTH(TRIM(zone_code)) > 0
                                                 AND CHAR_LENGTH(TRIM(zone_name)) > 0
                                                 AND CHAR_LENGTH(TRIM(seat_label)) > 0
                                             ),

                                     CONSTRAINT ck_seat_position
                                         CHECK (
                                             row_no > 0
                                                 AND segment_no > 0
                                                 AND position_no > 0
                                                 AND seat_offset >= 0
                                             ),

                                     CONSTRAINT ck_seat_price
                                         CHECK (price BETWEEN 0.01 AND 999999.99),

                                     CONSTRAINT ck_seat_status
                                         CHECK (status IN ('AVAILABLE', 'HELD', 'SOLD')),

                                     CONSTRAINT ck_seat_occupation
                                         CHECK (
                                             (
                                                 status = 'AVAILABLE'
                                                     AND current_order_id IS NULL
                                                     AND hold_until IS NULL
                                                 )
                                                 OR (
                                                 status = 'HELD'
                                                     AND current_order_id IS NOT NULL
                                                     AND hold_until IS NOT NULL
                                                 )
                                                 OR (
                                                 status = 'SOLD'
                                                     AND current_order_id IS NOT NULL
                                                     AND hold_until IS NULL
                                                 )
                                             )
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;