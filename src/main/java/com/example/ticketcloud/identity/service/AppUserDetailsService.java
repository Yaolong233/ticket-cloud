package com.example.ticketcloud.identity.service;

import com.example.ticketcloud.identity.mapper.AppUserMapper;
import com.example.ticketcloud.identity.model.AppUser;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
public class AppUserDetailsService implements UserDetailsService {
    private final AppUserMapper mapper;
    AppUserDetailsService(AppUserMapper mapper){
        this.mapper = mapper;
    }
    @Override
    public UserDetails loadUserByUsername(String username){
        String lowerUserName = username.toLowerCase(Locale.ROOT);
        AppUser user = mapper.findByUsername(lowerUserName);
        if(user == null){
            throw new UsernameNotFoundException("用户名不存在");
        }

        return User.withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .roles(user.getRole())
                .disabled(!Boolean.TRUE.equals(user.getEnabled()))
                .build();
    }
}
