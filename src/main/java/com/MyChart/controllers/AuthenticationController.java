package com.MyChart.controllers;

import com.MyChart.dto.CsrfResponse;
import com.MyChart.dto.PasswordResetDtos.ConfirmResetRequest;
import com.MyChart.dto.PasswordResetDtos.RequestResetRequest;
import com.MyChart.services.PasswordResetService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import com.MyChart.dto.SessionResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Profile({"local", "staging", "prod"})
public class AuthenticationController {
    private final PasswordResetService passwordReset;
    private final org.springframework.beans.factory.ObjectProvider<com.MyChart.testlab.TestLabService> testLab;

    public AuthenticationController(PasswordResetService passwordReset,
            org.springframework.beans.factory.ObjectProvider<com.MyChart.testlab.TestLabService> testLab) {
        this.passwordReset = passwordReset;
        this.testLab = testLab;
    }

    /** Always 202, whether or not the account exists. */
    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void requestPasswordReset(@Valid @RequestBody RequestResetRequest request) {
        passwordReset.request(request.email());
    }

    @PostMapping("/password-reset/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmPasswordReset(@Valid @RequestBody ConfirmResetRequest request) {
        passwordReset.confirm(request);
    }

    @GetMapping("/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getHeaderName(), token.getToken());
    }

    @GetMapping("/me")
    public SessionResponse me(Authentication authentication) {
        return new SessionResponse(
                authentication.getName(),
                // Roles only: Spring Security 7 also records how the user proved who they are (FACTOR_PASSWORD, ...).
                authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                        .filter(authority -> authority.startsWith("ROLE_")).toList(),
                testLab.getIfAvailable() != null && authentication.getAuthorities().stream()
                        .anyMatch(role -> role.getAuthority().equals("ROLE_PLATFORM_ADMIN")));
    }
}
