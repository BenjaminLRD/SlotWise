package com.slotwise.identity;

import java.util.UUID;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * After a password change every other session of the user is ended (their credential stamp no longer matches, see
 * {@code ActiveAccountFilter}). The session that made the change must stay signed in, so it is re-bound to the new
 * credentials, and its id is rotated because the credentials changed.
 */
@Component
public class SessionCredentialRefresh {

    private final UserRepository users;
    private final HttpSessionSecurityContextRepository contextRepository = new HttpSessionSecurityContextRepository();

    SessionCredentialRefresh(UserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public void rebind(UUID userId, HttpServletRequest request, HttpServletResponse response) {
        User user = users.findById(userId).orElseThrow();
        AccountUserDetails principal = new AccountUserDetails(user);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        SecurityContextHolder.setContext(context);
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        contextRepository.saveContext(context, request, response);
    }
}
