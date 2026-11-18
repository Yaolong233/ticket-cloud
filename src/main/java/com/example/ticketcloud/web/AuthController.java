package com.example.ticketcloud.web;

import com.example.ticketcloud.common.exception.BusinessConflictException;
import com.example.ticketcloud.identity.model.AppUser;
import com.example.ticketcloud.identity.service.RegistrationService;
import com.example.ticketcloud.identity.service.UserQueryService;
import com.example.ticketcloud.web.dto.RegisterRequest;
import com.example.ticketcloud.web.dto.UserResponse;
import jakarta.validation.Valid;
import org.apache.catalina.User;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 处理注册、当前用户和 CSRF 令牌查询请求。 */
@RestController
public class AuthController {
    private final RegistrationService service;
    private final UserQueryService userQueryService;
    /** 注入AuthController执行业务所需的依赖。 */
    AuthController(RegistrationService service , UserQueryService userQueryService){
        this.service = service;
        this.userQueryService = userQueryService;
    }
    /** 使用提交的用户名和密码注册账号。 */
    @PostMapping("/api/v1/auth/register")
    public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request){
        AppUser user;
        try {
            user = service.register(
                    request.getUsername(), request.getPassword());
        } catch (BusinessConflictException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, exception.getMessage(), exception);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
        UserResponse response = new UserResponse();
        response.setId(user.getId().toString());
        response.setUsername(user.getUsername());
        response.setRole(user.getRole());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);

    }
    /** 返回后续写请求需要携带的 CSRF 令牌。 */
    @GetMapping("/api/v1/auth/csrf")
    public CsrfToken csrf(CsrfToken csrfToken) {
        return csrfToken;
    }
    /** 返回当前登录用户的身份信息。 */
    @GetMapping("/api/v1/auth/me")
    public ResponseEntity<UserResponse> me(Authentication authentication){
        String username = authentication.getName();
        AppUser user = userQueryService.findByUsername(username);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        UserResponse response = new UserResponse();
        response.setId(user.getId().toString());
        response.setRole(user.getRole());
        response.setUsername(user.getUsername());
        return ResponseEntity.ok(response);
    }
}
