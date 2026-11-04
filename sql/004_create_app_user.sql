USE ticket_cloud;

SET time_zone = '+00:00';

CREATE TABLE app_user (
                          id BIGINT NOT NULL AUTO_INCREMENT,
                          username VARCHAR(50) NOT NULL,
                          password_hash VARCHAR(255) NOT NULL,

                          role VARCHAR(16) COLLATE utf8mb4_0900_as_cs
                              NOT NULL DEFAULT 'USER',
                          enabled TINYINT NOT NULL DEFAULT 1,

                          created_at DATETIME(6) NOT NULL
                              DEFAULT CURRENT_TIMESTAMP(6),

                          PRIMARY KEY (id),
                          UNIQUE (username),

                          CONSTRAINT ck_user_role
                              CHECK (role IN ('USER', 'ADMIN')),

                          CONSTRAINT ck_user_enabled
                              CHECK (enabled IN (0, 1))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4;