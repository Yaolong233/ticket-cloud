package com.example.ticketcloud.common.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;

@Mapper
public interface DatabaseTimeMapper {
    @Select("select utc_timestamp(6)")
    LocalDateTime currentUtcTime();
}
