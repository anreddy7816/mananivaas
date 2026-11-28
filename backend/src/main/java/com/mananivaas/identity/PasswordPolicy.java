package com.mananivaas.identity;

import java.util.List;

import org.springframework.http.HttpStatus;

import com.mananivaas.common.error.ApiException;

public final class PasswordPolicy {
    public static final int MIN = 10;
    public static final int MAX = 128;

    private PasswordPolicy() {
    }

    public static void check(String password, String field) {
        if (password == null || password.length() < MIN || password.length() > MAX || password.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Password does not meet policy",
                    List.of(new ApiException.FieldError(field, "PASSWORD_POLICY",
                            "Password must be " + MIN + " to " + MAX + " characters")));
        }
    }
}
