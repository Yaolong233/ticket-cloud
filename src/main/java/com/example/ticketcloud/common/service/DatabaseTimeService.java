package com.example.ticketcloud.common.service;

import com.example.ticketcloud.common.mapper.DatabaseTimeMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
public class DatabaseTimeService {
    private final DatabaseTimeMapper databaseTimeMapper;
    DatabaseTimeService(DatabaseTimeMapper databaseTimeMapper){
        this.databaseTimeMapper = databaseTimeMapper;
    }
    public LocalDateTime currentUtcTime(){
        return databaseTimeMapper.currentUtcTime();
    }
}
