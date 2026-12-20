package com.MyChart.dto;

import com.MyChart.utils.PasswordHasher;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class PasswordResetDtos {
    private PasswordResetDtos() {}

    public record RequestResetRequest(@NotBlank @Email @Size(max = 254) String email) {}

    public record ConfirmResetRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9_-]{43}$") String token,
            @NotBlank @Size(min = 12, max = 72) String password) {
        @AssertTrue(message = "Password must not exceed 72 UTF-8 bytes")
        public boolean isPasswordWithinByteLimit() {
            return PasswordHasher.withinByteLimit(password);
        }
    }
}
