package com.MyChart.utils;

import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

@Component
public class PasswordHasher {

    private static final int BCRYPT_MAX_BYTES = 72;
    private final PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();

    public static boolean withinByteLimit(String password) {
        return password != null && password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES;
    }

    public String hash(String password) {
        Objects.requireNonNull(password, "password");
        if (password.isBlank() || !withinByteLimit(password)) {
            throw new IllegalArgumentException("Password must not be blank or exceed 72 UTF-8 bytes");
        }
        return encoder.encode(password);
    }

    public boolean matches(String password, String encodedPassword) {
        Objects.requireNonNull(password, "password");
        Objects.requireNonNull(encodedPassword, "encodedPassword");
        if (!withinByteLimit(password)) {
            return false;
        }
        return encoder.matches(password, encodedPassword);
    }
}
