USE ticket_cloud;

ALTER TABLE ticket_session_seat
    ADD INDEX idx_seat_session_order_status (session_id, current_order_id, status)
        COMMENT '定位本单待释放或待售出的座位';

ALTER TABLE ticket_order
    ADD INDEX idx_order_session_status_created (session_id, status, created_at, id)
        COMMENT '管理端按场次和状态查询及稳定排序';