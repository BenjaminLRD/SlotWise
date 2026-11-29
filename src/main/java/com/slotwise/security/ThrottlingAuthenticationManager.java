package com.slotwise.security;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.slotwise.identity.EmailNormalizer;

/**
 * Puts {@link LoginThrottle} in front of the real authentication for EVERY way of signing in: the browser form and the
 * JSON endpoint both authenticate through this one manager, so neither can be used to get around the limit.
 *
 * <p>The client address is the servlet container's remote address. Behind a reverse proxy that is the proxy's address
 * unless the operator turns on Tomcat's forwarded-header handling for trusted proxies (docs/deployment.md), in which case
 * the container has already replaced it with the real client address; the application never reads {@code X-Forwarded-For}
 * itself, so an arbitrary client cannot choose the address it is counted under.
 */
class ThrottlingAuthenticationManager implements AuthenticationManager {

    static final int MAX_KEY_LENGTH = 320;

    private final AuthenticationManager delegate;
    private final LoginThrottle throttle;

    ThrottlingAuthenticationManager(AuthenticationManager delegate, LoginThrottle throttle) {
        this.delegate = delegate;
        this.throttle = throttle;
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        String account = boundedKey(EmailNormalizer.normalize(String.valueOf(authentication.getName())));
        String client = clientAddress();
        LoginThrottle.Permit permit = throttle.acquire(account, client);
        if (!permit.allowed()) {
            throw new TooManyLoginAttemptsException(permit.retryAfterSeconds());
        }
        Authentication result = delegate.authenticate(authentication);
        throttle.succeeded(account, client);
        return result;
    }

    /** A key is never longer than any real address; an oversized name cannot be used to fill the throttle's memory. */
    private static String boundedKey(String value) {
        return value.length() > MAX_KEY_LENGTH ? value.substring(0, MAX_KEY_LENGTH) : value;
    }

    private static String clientAddress() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servlet && servlet.getRequest().getRemoteAddr() != null) {
            return servlet.getRequest().getRemoteAddr();
        }
        return "unknown";
    }
}
