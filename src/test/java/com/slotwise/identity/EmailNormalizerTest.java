package com.slotwise.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EmailNormalizerTest {

    @ParameterizedTest
    @CsvSource({
            "Alice@Example.COM, alice@example.com",
            "'  bob@example.com  ', bob@example.com",
            "MiXeD.Case+Tag@Sub.Example.org, mixed.case+tag@sub.example.org"
    })
    void trimsAndLowerCases(String input, String expected) {
        assertThat(EmailNormalizer.normalize(input)).isEqualTo(expected);
    }

    @Test
    void foldsCompatibilityCharactersSoLookalikesCollide() {
        // U+FF21 FULLWIDTH LATIN CAPITAL LETTER A normalizes (NFKC) to "A", then to "a".
        assertThat(EmailNormalizer.normalize("Ａlice@example.com")).isEqualTo("alice@example.com");
    }

    @Test
    void isIdempotent() {
        String once = EmailNormalizer.normalize("  Alice@Example.com ");
        assertThat(EmailNormalizer.normalize(once)).isEqualTo(once);
    }

    @Test
    void rejectsNull() {
        assertThatNullPointerException().isThrownBy(() -> EmailNormalizer.normalize(null));
    }
}
