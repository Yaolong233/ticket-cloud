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

@RestController
public class AuthController {
    private final RegistrationService service;
    private final UserQueryService userQueryService;
    AuthController(RegistrationService service , UserQueryService userQueryService){
        this.service = service;
        this.userQueryService = userQueryService;
    }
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
    @GetMapping("/api/v1/auth/csrf")
    public CsrfToken csrf(CsrfToken csrfToken) {
        return csrfToken;
    }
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
