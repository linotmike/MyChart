package com.MyChart.config;

import com.MyChart.utils.PasswordHasher;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

import java.io.IOException;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder(PasswordHasher hasher) {
        return new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                return hasher.hash(rawPassword.toString());
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                return hasher.matches(rawPassword.toString(), encodedPassword);
            }
        };
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http, ObjectMapper mapper, Environment environment
    ) throws Exception {
        http.requestCache(cache -> cache.disable())
                .httpBasic(basic -> basic.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeProblem(response, mapper, HttpStatus.UNAUTHORIZED, "Authentication required"))
                        .accessDeniedHandler((request, response, exception) ->
                                writeProblem(response, mapper, HttpStatus.FORBIDDEN, "Access denied")));

        if (environment.acceptsProfiles(Profiles.of("local"))) {
            http.authorizeHttpRequests(access -> access
                            // Let Spring's internal error dispatch through, so a missing endpoint answers 404
                            // (and other errors keep their status) instead of every error becoming 403.
                            // The original request was already authorized; this exposes no data.
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/invitations/accept").permitAll()
                            .requestMatchers("/api/v1/invitations/**").hasRole("PROVIDER")
                            .requestMatchers("/api/v1/access/**").hasAnyRole("PROVIDER", "STAFF", "PATIENT")
                            .requestMatchers("/api/v1/patients", "/api/v1/patients/**")
                                .hasAnyRole("PROVIDER", "STAFF", "PATIENT")
                            .requestMatchers(HttpMethod.GET, "/api/v1/providers", "/api/v1/providers/**")
                                .hasAnyRole("PROVIDER", "STAFF", "PATIENT")
                            .requestMatchers(HttpMethod.PUT, "/api/v1/providers/*/availability")
                                .hasAnyRole("PROVIDER", "STAFF")
                            .requestMatchers(HttpMethod.POST, "/api/v1/providers/*/time-off")
                                .hasAnyRole("PROVIDER", "STAFF")
                            .requestMatchers(HttpMethod.POST, "/api/v1/onboarding/provider-applications").permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/v1/onboarding/provider").hasRole("PROVIDER")
                            .requestMatchers(HttpMethod.GET, "/api/v1/onboarding/provider-applications")
                                .hasRole("PLATFORM_ADMIN")
                            .requestMatchers(HttpMethod.POST, "/api/v1/onboarding/provider-applications/*/approve",
                                    "/api/v1/onboarding/provider-applications/*/deny").hasRole("PLATFORM_ADMIN")
                            .requestMatchers(HttpMethod.GET, "/api/v1/facilities", "/api/v1/facilities/**")
                                .hasAnyRole("PROVIDER", "STAFF", "PATIENT", "PLATFORM_ADMIN")
                            .requestMatchers("/api/v1/admin/**").hasRole("PLATFORM_ADMIN")
                            .requestMatchers("/api/v1/auth/me").authenticated()
                            .anyRequest().denyAll())
                    .formLogin(login -> login
                            .loginProcessingUrl("/api/v1/auth/login")
                            .usernameParameter("email")
                            .successHandler((request, response, authentication) ->
                                    response.setStatus(HttpServletResponse.SC_NO_CONTENT))
                            .failureHandler((request, response, exception) ->
                                    writeProblem(response, mapper, HttpStatus.UNAUTHORIZED, "Invalid credentials")))
                    .logout(logout -> logout
                            .logoutUrl("/api/v1/auth/logout")
                            .deleteCookies("JSESSIONID")
                            .logoutSuccessHandler((request, response, authentication) ->
                                    response.setStatus(HttpServletResponse.SC_NO_CONTENT)));
        } else {
            http.authorizeHttpRequests(access -> access.anyRequest().denyAll())
                    .formLogin(login -> login.disable())
                    .logout(logout -> logout.disable());
        }
        return http.build();
    }

    private void writeProblem(
            HttpServletResponse response, ObjectMapper mapper, HttpStatus status, String detail
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
    }
}
