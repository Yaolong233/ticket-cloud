USE ticket_cloud;

SET time_zone = '+00:00';
create table ticket_user_quota(
    user_id bigint not null ,
    session_id bigint not null ,
    held_count int not null DEFAULT 0,
    paid_count int not null DEFAULT 0,
    primary key (user_id , session_id),
    CONSTRAINT fk_quota_user
        FOREIGN KEY (user_id)
            REFERENCES app_user(id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,
    CONSTRAINT fk_quota_session
        FOREIGN KEY (session_id)
            REFERENCES ticket_session(id)
            ON DELETE RESTRICT
            ON UPDATE RESTRICT,
    CONSTRAINT ck_quota_count
        CHECK (
            held_count >= 0
                AND paid_count >= 0
            )
)ENGINE = InnoDB
 DEFAULT CHARSET = utf8mb4;