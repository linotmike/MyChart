package com.MyChart.connect;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * The FHIR endpoint used by connected EMRs. Separate from the web app's sign-in: no cookies or sessions,
 * no CSRF (there is no browser), and every request carries the facility's key as a Bearer token.
 */
@Configuration
@Profile({"local", "staging", "prod"})
public class FhirSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain fhirFilterChain(HttpSecurity http, IntegrationKeyService keys, ObjectMapper mapper) throws Exception {
        http.securityMatcher("/fhir/**")
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())
                .addFilterBefore(new KeyFilter(keys), AnonymousAuthenticationFilter.class)
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> outcome(response, mapper, 401,
                                "security", "Send this facility's integration key as: Authorization: Bearer mcfk_…"))
                        .accessDeniedHandler((request, response, exception) -> outcome(response, mapper, 403,
                                "forbidden", "Access denied")))
                .authorizeHttpRequests(access -> access
                        .requestMatchers(HttpMethod.GET, "/fhir/r4/metadata").permitAll()
                        .anyRequest().hasRole("INTEGRATION"));
        return http.build();
    }

    static void outcome(HttpServletResponse response, ObjectMapper mapper, int status, String code, String text) throws IOException {
        response.setStatus(status);
        response.setContentType("application/fhir+json");
        if (status == 401) response.setHeader("WWW-Authenticate", "Bearer");
        mapper.writeValue(response.getOutputStream(), Map.of("resourceType", "OperationOutcome",
                "issue", List.of(Map.of("severity", "error", "code", code, "diagnostics", text))));
    }

    static final class KeyFilter extends OncePerRequestFilter {
        private final IntegrationKeyService keys;

        KeyFilter(IntegrationKeyService keys) {
            this.keys = keys;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            if (header != null && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                keys.authenticate(header.substring(7).trim()).ifPresent(client -> {
                    var principal = new IntegrationPrincipal(client.getId(), client.getFacility().getId(), client.getName());
                    var context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                            List.of(new SimpleGrantedAuthority("ROLE_INTEGRATION"))));
                    SecurityContextHolder.setContext(context);
                });
            }
            try {
                chain.doFilter(request, response);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }
    }
}
