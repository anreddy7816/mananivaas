package com.mananivaas.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.mananivaas.common.util.Identifiers;

class IdentifiersTest {

    @ParameterizedTest
    @ValueSource(strings = {"9876543210", "+91 98765 43210", "+919876543210", "919876543210", "09876543210", "98765-43210"})
    void normalizesIndianMobiles(String raw) {
        assertThat(Identifiers.normalizeMobile(raw)).contains("+919876543210");
    }

    @ParameterizedTest
    @ValueSource(strings = {"12345", "5876543210", "+1 4155551234", "98765432101", "abc"})
    void rejectsInvalidMobiles(String raw) {
        assertThat(Identifiers.normalizeMobile(raw)).isEmpty();
    }

    @Test
    void normalizesEmailCase() {
        assertThat(Identifiers.normalizeEmail("  Ravi.K@Example.COM ")).contains("ravi.k@example.com");
        assertThat(Identifiers.normalizeEmail("not-an-email")).isEmpty();
        assertThat(Identifiers.normalizeEmail("a@b")).isEmpty();
    }

    @Test
    void masksIdentifiers() {
        assertThat(Identifiers.mask("ravi@example.com")).isEqualTo("r***@example.com");
        assertThat(Identifiers.mask("+919876543210")).isEqualTo("*********3210");
    }
}
