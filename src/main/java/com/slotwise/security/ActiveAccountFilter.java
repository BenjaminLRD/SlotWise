package com.slotwise.security;

import java.io.IOException;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.slotwise.identity.AccountUserDetails;
import com.slotwise.identity.UserRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Ends the session of an account that was disabled after the user signed in. Sessions otherwise outlive
 * account changes; this costs one primary-key lookup per authenticated request.
 */
class ActiveAccountFilter extends OncePerRequestFilter {

    private final UserRepository users;

    ActiveAccountFilter(UserRepository users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AccountUserDetails principal
                && !stillValid(principal)) {
            SecurityContextHolder.clearContext();
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
        }
        chain.doFilter(request, response);
    }

    /**
     * The session is valid while the account is ACTIVE and its password is the one the session was created with:
     * disabling an account or changing its password ends every other session at the next request.
     */
    private boolean stillValid(AccountUserDetails principal) {
        return users.findPasswordHashOfActive(principal.id())
                .map(hash -> AccountUserDetails.stampOf(hash).equals(principal.credentialStamp()))
                .orElse(false);
    }
}
