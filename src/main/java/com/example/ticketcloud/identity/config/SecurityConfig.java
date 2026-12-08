package com.example.ticketcloud.identity.config;

import com.example.ticketcloud.common.exception.ErrorCode;
import com.example.ticketcloud.web.ApiExceptionHandler;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 配置接口访问权限、会话登录、退出及统一 JSON 安全错误响应。 */
@Configuration
public class SecurityConfig {

    private final boolean devEndpointsEnabled;

    public SecurityConfig(@Value("${ticket.dev-endpoints.enabled:true}") boolean devEndpointsEnabled) {
        this.devEndpointsEnabled = devEndpointsEnabled;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(auth -> {
            auth.requestMatchers(HttpMethod.GET, "/", "/index.html", "/admin.html", "/*.js", "/*.css", "/favicon.ico").permitAll();
            auth.requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll();
            auth.requestMatchers(HttpMethod.POST, "/api/v1/auth/register").permitAll();
            if (devEndpointsEnabled) {
                auth.requestMatchers("/api/dev/**", "/api/v1/admin/**").hasRole("ADMIN");
            } else {
                auth.requestMatchers("/api/v1/admin/**").hasRole("ADMIN");
                auth.requestMatchers("/api/dev/**").permitAll();
            }
            auth.requestMatchers(HttpMethod.GET, "/api/v1/sessions/*/seats").permitAll();
            auth.requestMatchers(HttpMethod.GET, "/api/v1/shows/*/sessions").permitAll();
            auth.requestMatchers(HttpMethod.GET, "/api/v1/shows/*").permitAll();
            auth.requestMatchers(HttpMethod.GET, "/api/v1/shows").permitAll();
            auth.anyRequest().authenticated();
        });
        if (!devEndpointsEnabled) {
            http.csrf(csrf -> csrf.ignoringRequestMatchers("/api/dev/**"));
        }
        http.logout(logout -> logout
                .logoutUrl("/api/v1/auth/logout")
                .logoutSuccessHandler((request, response, authentication) ->
                        response.setStatus(HttpServletResponse.SC_NO_CONTENT))
        );
        http.formLogin(form -> form
                .loginProcessingUrl("/api/v1/auth/login")
                .successHandler((request, response, authentication) ->
                        response.setStatus(HttpServletResponse.SC_OK))
                .failureHandler((request, response, exception) ->
                        writeErrorResponse(response, ErrorCode.BAD_CREDENTIALS, "用户名或密码错误"))
                .permitAll()
        );

        http.exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, exception) ->
                        writeErrorResponse(response, ErrorCode.AUTH_REQUIRED, "请先登录"))
                .accessDeniedHandler((request, response, accessDeniedException) -> {
                    if (accessDeniedException instanceof CsrfException) {
                        writeErrorResponse(response, ErrorCode.CSRF_INVALID, "CSRF 令牌缺失或无效");
                    } else {
                        writeErrorResponse(response, ErrorCode.ADMIN_REQUIRED, "需要管理员权限");
                    }
                })
        );

        return http.build();
    }

    private void writeErrorResponse(HttpServletResponse response, ErrorCode errorCode, String message) throws IOException {
        String requestId = ApiExceptionHandler.generateRequestId();
        response.setStatus(errorCode.getStatus().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String json = String.format(
                "{\"error\":{\"code\":\"%s\",\"message\":\"%s\"},\"requestId\":\"%s\"}",
                errorCode.getCode(),
                message,
                requestId
        );
        response.getWriter().write(json);
    }
}
