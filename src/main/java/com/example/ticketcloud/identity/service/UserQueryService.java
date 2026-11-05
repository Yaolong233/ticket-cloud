package com.example.ticketcloud.identity.service;

import com.example.ticketcloud.identity.mapper.AppUserMapper;
import com.example.ticketcloud.identity.model.AppUser;
import org.springframework.stereotype.Service;

@Service
public class UserQueryService {
    private final AppUserMapper mapper;
    UserQueryService(AppUserMapper mapper){
        this.mapper = mapper;
    }
    public AppUser findByUsername(String username){
        return mapper.findByUsername(username);
    }
}
