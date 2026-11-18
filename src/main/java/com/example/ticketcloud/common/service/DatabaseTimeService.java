package com.example.ticketcloud.common.service;

import com.example.ticketcloud.common.mapper.DatabaseTimeMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/** 向业务流程提供数据库当前时间。 */
@Service
public class DatabaseTimeService {
    private final DatabaseTimeMapper databaseTimeMapper;
    /** 注入DatabaseTimeService执行业务所需的依赖。 */
    DatabaseTimeService(DatabaseTimeMapper databaseTimeMapper){
        this.databaseTimeMapper = databaseTimeMapper;
    }
    /** 读取数据库当前的 UTC 时间。 */
    public LocalDateTime currentUtcTime(){
        return databaseTimeMapper.currentUtcTime();
    }
}
