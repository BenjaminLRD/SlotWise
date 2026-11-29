package com.slotwise.identity;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Objects;

/**
 * The single place that defines what "the same email address" means: Unicode NFKC, surrounding whitespace
 * removed, lower case. Every lookup and every stored value must go through it.
 */
public final class EmailNormalizer {

    private EmailNormalizer() {
    }

    public static String normalize(String email) {
        Objects.requireNonNull(email, "email");
        return Normalizer.normalize(email, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }
}
