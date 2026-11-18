package com.example.ticketcloud.common.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

/** 从数据库读取用于交易判定的 UTC 时间。 */
@Mapper
public interface DatabaseTimeMapper {
    /** 读取数据库当前的 UTC 时间。 */
    @Select("select utc_timestamp(6)")
    LocalDateTime currentUtcTime();
}
