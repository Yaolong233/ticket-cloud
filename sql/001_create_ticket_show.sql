USE ticket_cloud;

SET time_zone = '+00:00';

CREATE TABLE ticket_show (
                             id BIGINT NOT NULL AUTO_INCREMENT COMMENT '演出ID',
                             title VARCHAR(200) NOT NULL COMMENT '演出名称',
                             description TEXT NULL COMMENT '演出介绍',
                             poster_url VARCHAR(1024) NULL COMMENT '海报地址',

                             created_at DATETIME(6) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6)
        COMMENT '创建时间',

                             updated_at DATETIME(6) NOT NULL
        DEFAULT CURRENT_TIMESTAMP(6)
        ON UPDATE CURRENT_TIMESTAMP(6)
        COMMENT '最后修改时间',

                             PRIMARY KEY (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '演出项目表';