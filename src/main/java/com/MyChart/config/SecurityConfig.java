package com.MyChart.config;

import com.MyChart.repositories.AccountRepository;
import com.MyChart.services.LoginAttemptService;
import com.MyChart.twostep.TwoStepService;
import com.MyChart.twostep.TwoStepSessions;
import com.MyChart.utils.PasswordHasher;
import tools.jackson.databind.ObjectMapper;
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
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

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
            HttpSecurity http, ObjectMapper mapper, Environment environment, LoginAttemptService attempts,
            TwoStepService twoStep, AccountRepository accounts, com.MyChart.sessions.SessionDirectory sessions,
            com.MyChart.services.AccessLogService log
    ) throws Exception {
        http.headers(headers -> headers
                        // The web app loads nothing from other sites. Inline styles are allowed for React style props.
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'self'; script-src 'self'; "
                                + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; font-src 'self'; connect-src 'self'; "
                                + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'"))
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", "camera=(), microphone=(), geolocation=(), payment=()")))
                .requestCache(cache -> cache.disable())
                .httpBasic(basic -> basic.disable())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeProblem(response, mapper, HttpStatus.UNAUTHORIZED, "Authentication required"))
                        .accessDeniedHandler((request, response, exception) ->
                                writeProblem(response, mapper, HttpStatus.FORBIDDEN, "Access denied")));

        // API documentation (Swagger UI) is open on a developer's machine only. Production turns springdoc off.
        boolean apiDocs = environment.acceptsProfiles(Profiles.of("local"));
        if (environment.acceptsProfiles(Profiles.of("local | staging | prod"))) {
            http.authorizeHttpRequests(access -> access
                            .requestMatchers(request -> apiDocs && "GET".equals(request.getMethod())
                                    && isApiDocs(request.getRequestURI().substring(request.getContextPath().length())))
                            .permitAll()
                            // Let Spring's internal error dispatch through, so a missing endpoint answers 404
                            // (and other errors keep their status) instead of every error becoming 403.
                            // The original request was already authorized; this exposes no data.
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                            // The web app itself (built into the server's static files in production) and health checks.
                            .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/favicon.svg", "/favicon.ico",
                                    "/robots.txt").permitAll()
                            .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness",
                                    "/actuator/health/readiness").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/password-reset/request",
                                    "/api/v1/auth/password-reset/confirm").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/invitations/accept").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/activation").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/proxies/accept").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/staff-invitations/accept").permitAll()
                            .requestMatchers(HttpMethod.POST, "/api/v1/patient-invitations/preview", "/api/v1/patient-invitations/accept").permitAll()
                            .requestMatchers("/api/v1/front-desk/**").hasAnyRole("PROVIDER", "STAFF")
                            .requestMatchers("/api/v1/pharmacy/**").hasAnyRole("PROVIDER", "STAFF")
                            .requestMatchers("/api/v1/queue", "/api/v1/queue/**").hasRole("PROVIDER")
                            .requestMatchers(HttpMethod.GET, "/api/v1/pharmacies").hasAnyRole("PATIENT", "PROVIDER", "STAFF")
                            .requestMatchers(HttpMethod.POST, "/api/v1/payments/webhook").permitAll()
                            .requestMatchers("/api/v1/payments/**").hasAnyRole("PROVIDER", "STAFF", "PATIENT")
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
                            .requestMatchers("/api/v1/organizations/**")
                                .hasAnyRole("PROVIDER", "STAFF", "PLATFORM_ADMIN")
                            .requestMatchers("/api/v1/messages/**").hasAnyRole("PROVIDER", "PATIENT")
                            .requestMatchers("/api/v1/inbox/**").hasRole("PROVIDER")
                            .requestMatchers(HttpMethod.POST, "/api/v1/record-requests/*/decision").hasAnyRole("PROVIDER", "PLATFORM_ADMIN")
                            // Two-step sign-in. Between the password and the code a session can reach only these.
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/two-step/verify")
                                .hasRole(TwoStepSessions.PENDING)
                            .requestMatchers(HttpMethod.GET, "/api/v1/auth/two-step")
                                .hasAnyRole(TwoStepSessions.SETUP, "PATIENT", "PROVIDER", "STAFF", "PLATFORM_ADMIN")
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/two-step/setup", "/api/v1/auth/two-step/enable")
                                .hasAnyRole(TwoStepSessions.SETUP, "PATIENT", "PROVIDER", "STAFF", "PLATFORM_ADMIN")
                            .requestMatchers(HttpMethod.POST, "/api/v1/auth/two-step/disable",
                                    "/api/v1/auth/two-step/recovery-codes")
                                .hasAnyRole("PATIENT", "PROVIDER", "STAFF", "PLATFORM_ADMIN")
                            .requestMatchers("/api/v1/dashboard/**").hasAnyRole("PROVIDER", "STAFF")
                            .requestMatchers("/api/v1/auth/sessions", "/api/v1/auth/sessions/**")
                                .hasAnyRole("PATIENT", "PROVIDER", "STAFF", "PLATFORM_ADMIN")
                            .requestMatchers("/api/v1/auth/me").authenticated()
                            .anyRequest().denyAll())
                    // The payment provider cannot send our CSRF token. The webhook changes nothing on its own:
                    // it only makes us ask the provider about a payment.
                    .csrf(csrf -> csrf.ignoringRequestMatchers("/api/v1/payments/webhook"))
                    // Signing in starts a new session (copying what the old one held) and deletes the old one, rather
                    // than renaming it. Sessions are shared by all servers in the database; a request still running
                    // on the old session then cannot write it back over the sign-in.
                    .sessionManagement(session -> session.sessionFixation(fixation -> fixation.migrateSession()))
                    .formLogin(login -> login
                            .loginProcessingUrl("/api/v1/auth/login")
                            .usernameParameter("email")
                            .successHandler((request, response, authentication) -> {
                                // The password was right. With two-step sign-in on, the session can only ask for
                                // the code; the failure count is cleared only once the code is right too.
                                var after = accounts.findByEmail(authentication.getName()).map(twoStep::afterPassword)
                                        .orElse(TwoStepService.AfterPassword.SIGNED_IN);
                                switch (after == null ? TwoStepService.AfterPassword.SIGNED_IN : after) {
                                    case SIGNED_IN -> {
                                        attempts.recordSuccess(authentication.getName());
                                        sessions.signedIn(request, authentication.getName());
                                        log.security(com.MyChart.models.AccessAction.SIGN_IN, com.MyChart.models.AccessOutcome.ALLOWED, authentication.getName(), null);
                                    }
                                    case CODE_NEEDED -> TwoStepSessions.hold(authentication, TwoStepSessions.PENDING, request, response);
                                    case SETUP_NEEDED -> {
                                        attempts.recordSuccess(authentication.getName());
                                        TwoStepSessions.hold(authentication, TwoStepSessions.SETUP, request, response);
                                    }
                                }
                                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                            })
                            .failureHandler((request, response, exception) -> {
                                if (exception instanceof LockedException) {
                                    log.security(com.MyChart.models.AccessAction.SIGN_IN_LOCKED, com.MyChart.models.AccessOutcome.DENIED, request.getParameter("email"), null);
                                    tooManyAttempts(response, mapper);
                                    return;
                                }
                                log.security(com.MyChart.models.AccessAction.SIGN_IN, com.MyChart.models.AccessOutcome.DENIED, request.getParameter("email"), null);
                                if (exception instanceof BadCredentialsException) {
                                    attempts.recordFailure(request.getParameter("email"), request.getRemoteAddr());
                                }
                                writeProblem(response, mapper, HttpStatus.UNAUTHORIZED, "Invalid credentials");
                            }))
                    .addFilterBefore(new LoginThrottleFilter(attempts, response -> tooManyAttempts(response, mapper)),
                            UsernamePasswordAuthenticationFilter.class)
                    // Tracks signed-in sessions for "where you're signed in", and signs out disabled accounts.
                    .addFilterAfter(new com.MyChart.sessions.SessionActivityFilter(sessions, accounts, log,
                            java.time.Duration.ofSeconds(environment.getProperty("mychart.sessions.recheck-seconds", Long.class, 60L)),
                            response -> {
                        try {
                            writeProblem(response, mapper, HttpStatus.UNAUTHORIZED, "Your session has ended. Sign in again.");
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }), org.springframework.security.web.authentication.AnonymousAuthenticationFilter.class)
                    .logout(logout -> logout
                            .logoutUrl("/api/v1/auth/logout")
                            .deleteCookies("JSESSIONID")
                            .logoutSuccessHandler((request, response, authentication) -> {
                                if (authentication != null) log.security(com.MyChart.models.AccessAction.SIGN_OUT, com.MyChart.models.AccessOutcome.ALLOWED, authentication.getName(), null);
                                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                            }));
        } else {
            http.authorizeHttpRequests(access -> access.anyRequest().denyAll())
                    .formLogin(login -> login.disable())
                    .logout(logout -> logout.disable());
        }
        return http.build();
    }

    private void tooManyAttempts(HttpServletResponse response, ObjectMapper mapper) throws IOException {
        response.setHeader("Retry-After", String.valueOf(LoginAttemptService.LOCK_DURATION.toSeconds()));
        writeProblem(response, mapper, HttpStatus.TOO_MANY_REQUESTS,
                "Too many failed sign-in attempts. Try again in 15 minutes, or reset your password.");
    }

    private void writeProblem(
            HttpServletResponse response, ObjectMapper mapper, HttpStatus status, String detail
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), ProblemDetail.forStatusAndDetail(status, detail));
    }

    private static boolean isApiDocs(String path) {
        return path.equals("/swagger-ui.html") || path.startsWith("/swagger-ui/")
                || path.equals("/v3/api-docs") || path.startsWith("/v3/api-docs/");
    }
}
