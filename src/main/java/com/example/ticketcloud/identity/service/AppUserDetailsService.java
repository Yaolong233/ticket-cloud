package com.example.ticketcloud.identity.service;

import com.example.ticketcloud.identity.mapper.AppUserMapper;
import com.example.ticketcloud.identity.model.AppUser;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Locale;

/** 向 Spring Security 提供用于认证的用户信息。 */
@Service
public class AppUserDetailsService implements UserDetailsService {
    private final AppUserMapper mapper;
    /** 注入AppUserDetailsService执行业务所需的依赖。 */
    AppUserDetailsService(AppUserMapper mapper){
        this.mapper = mapper;
    }
    /** 读取账号凭据和权限供 Spring Security 登录验证。 */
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
