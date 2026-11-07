USE ticket_cloud;

SET time_zone = '+00:00';
create table ticket_order_item(
    id bigint primary key auto_increment not null ,
    order_id bigint not null ,
    session_seat_id bigint not null ,
    seat_label VARCHAR(32) not null ,
    deal_price DECIMAL(10,2) not null ,

    UNIQUE KEY uk_order_item_order_seat (order_id, session_seat_id),

    CONSTRAINT fk_order_item_order
        FOREIGN KEY (order_id) REFERENCES ticket_order (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_order_item_seat
        FOREIGN KEY (session_seat_id) REFERENCES ticket_session_seat (id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,

    CONSTRAINT ck_order_item_deal_price
        CHECK (deal_price BETWEEN 0.01 AND 999999.99)
)ENGINE = InnoDB
 DEFAULT CHARSET = utf8mb4;
