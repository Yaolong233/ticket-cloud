package com.example.ticketcloud.identity.service;

import com.example.ticketcloud.identity.mapper.AppUserMapper;
import com.example.ticketcloud.identity.model.AppUser;
import org.springframework.stereotype.Service;

/** 按用户名查找用户账号。 */
@Service
public class UserQueryService {
    private final AppUserMapper mapper;
    /** 注入UserQueryService执行业务所需的依赖。 */
    UserQueryService(AppUserMapper mapper){
        this.mapper = mapper;
    }
    /** 按用户名读取用户账号。 */
    public AppUser findByUsername(String username){
        return mapper.findByUsername(username);
    }
}
