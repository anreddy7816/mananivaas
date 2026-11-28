package com.mananivaas.identity;

import java.util.List;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.Identifiers;

/**
 * Finds or creates people by normalized email/mobile.
 *
 * <p>Security rule: identifiers supplied by a society admin are NEVER attached to an existing user.
 * Otherwise an admin could add their own email to someone else's account and take it over through
 * the invitation link. An existing user is invited through the identifiers they already own.
 */
@Service
public class UserDirectory {

    public record Identity(String email, String mobile) {
    }

    private final UserRepository users;

    public UserDirectory(UserRepository users) {
        this.users = users;
    }

    /** Normalizes and validates; throws 400 with field errors if neither identifier is valid. */
    public static Identity normalize(String rawEmail, String rawMobile) {
        String email = blankToNull(rawEmail);
        String mobile = blankToNull(rawMobile);
        Optional<String> e = Identifiers.normalizeEmail(email);
        Optional<String> m = Identifiers.normalizeMobile(mobile);
        if (email != null && e.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid email",
                    List.of(new ApiException.FieldError("email", "INVALID_EMAIL", "Invalid email address")));
        }
        if (mobile != null && m.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Invalid mobile",
                    List.of(new ApiException.FieldError("mobile", "INVALID_MOBILE", "Invalid Indian mobile number")));
        }
        if (e.isEmpty() && m.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Email or mobile is required",
                    List.of(new ApiException.FieldError("email", "IDENTIFIER_REQUIRED", "Provide an email or mobile")));
        }
        return new Identity(e.orElse(null), m.orElse(null));
    }

    /** @return the existing user matching the identity, or empty. 409 if email and mobile belong to different users. */
    @Transactional(readOnly = true)
    public Optional<User> find(Identity id) {
        Optional<User> byEmail = id.email() == null ? Optional.empty() : users.findByEmail(id.email());
        Optional<User> byMobile = id.mobile() == null ? Optional.empty() : users.findByMobile(id.mobile());
        if (byEmail.isPresent() && byMobile.isPresent() && !byEmail.get().getId().equals(byMobile.get().getId())) {
            throw ApiException.conflict("IDENTITY_CONFLICT", "Email and mobile belong to different people");
        }
        return byEmail.isPresent() ? byEmail : byMobile;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public User findOrCreate(String fullName, Identity id, String locale) {
        return find(id).orElseGet(() -> users.save(new User(fullName.trim(), id.email(), id.mobile(), locale)));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
