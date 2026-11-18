package com.example.ticketcloud.identity.service;

import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.identity.config.PasswordConfig;
import com.example.ticketcloud.identity.mapper.AppUserMapper;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.web.dto.RegisterRequest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** 校验注册信息并保存新用户。 */
@Service
public class RegistrationService {
    private final AppUserMapper mapper;
    private final PasswordEncoder passwordEncoder;

    /** 注入RegistrationService执行业务所需的依赖。 */
    RegistrationService(AppUserMapper mapper, PasswordEncoder passwordEncoder){
        this.mapper = mapper;
        this.passwordEncoder = passwordEncoder;
    }
    /** 使用提交的用户名和密码注册账号。 */
    public AppUser register(String username , String password){
        String normalizedUsername = username.toLowerCase(Locale.ROOT);
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("密码的 UTF-8 长度不能超过 72 字节");
        }

        if (mapper.findByUsername(normalizedUsername) != null) {
            throw new BusinessConflictException("用户名已存在");
        }
        String passwordHash = passwordEncoder.encode(password);
        //生产hash
        AppUser user = new AppUser();
        user.setUsername(normalizedUsername);
        user.setEnabled(true);
        user.setRole("USER");
        user.setPasswordHash(passwordHash);
        int affectedRows;
        try {
            affectedRows = mapper.insert(user);
        } catch (DuplicateKeyException exception) {
            throw new BusinessConflictException("用户名已存在");
        }

        if (affectedRows != 1) {
            throw new IllegalStateException("注册失败，插入行数不符合预期");
        }
        return user;
    }
}
