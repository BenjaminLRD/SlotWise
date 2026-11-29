package com.slotwise.identity;

import java.io.Serial;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * The authenticated principal kept in the HTTP session. It carries identity only: authorities are empty
 * because roles are organization-specific and are looked up per request (see the organization module),
 * so a role change or deactivation takes effect immediately instead of living in a stale session.
 */
public final class AccountUserDetails implements UserDetails, CredentialsContainer {

    @Serial
    private static final long serialVersionUID = 1L;

    private final UUID id;
    private final String email;
    private final String fullName;
    private final boolean enabled;
    private String passwordHash;
    private final String credentialStamp;

    public AccountUserDetails(User user) {
        this.id = user.getId();
        this.email = user.getEmail();
        this.fullName = user.getFullName();
        this.enabled = user.getStatus() == UserStatus.ACTIVE;
        this.passwordHash = user.getPasswordHash();
        this.credentialStamp = stampOf(user.getPasswordHash());
    }

    /**
     * A fingerprint of the password hash this session was authenticated with (it survives {@link #eraseCredentials}).
     * When the password changes, the stored hash no longer matches and the session is ended (see ActiveAccountFilter).
     */
    public String credentialStamp() {
        return credentialStamp;
    }

    /** SHA-256 of a password hash, in hex. The hash itself is not kept in the session after authentication. */
    public static String stampOf(String passwordHash) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(passwordHash).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex); // SHA-256 is mandatory in every JVM
        }
    }

    public UUID id() {
        return id;
    }

    public String fullName() {
        return fullName;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of();
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void eraseCredentials() {
        this.passwordHash = null;
    }
}
