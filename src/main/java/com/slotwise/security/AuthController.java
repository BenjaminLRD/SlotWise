package com.slotwise.security;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.slotwise.identity.AccountUserDetails;
import com.slotwise.identity.EmailNormalizer;
import com.slotwise.identity.UserService;
import com.slotwise.identity.dto.LoginRequest;
import com.slotwise.identity.dto.RegisterRequest;
import com.slotwise.identity.dto.UserResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * JSON entry points for the same session-based authentication the browser forms use. Logout is handled
 * by the filter chain ({@code POST /api/v1/auth/logout}).
 *
 * <p>CSRF protection stays on for these endpoints: clients first call {@code GET /api/v1/auth/csrf} and send
 * the returned token in the returned header name on every state-changing request.
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final UserService users;
    private final AuthenticationManager authenticationManager;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();
    private final SessionAuthenticationStrategy sessionStrategy = new ChangeSessionIdAuthenticationStrategy();

    AuthController(UserService users, AuthenticationManager authenticationManager) {
        this.users = users;
        this.authenticationManager = authenticationManager;
    }

    /**
     * The sign-in throttle refused the attempt (before any password was checked). 429 with Retry-After and one generic
     * message that is the same for every account name, existing or not.
     */
    @org.springframework.web.bind.annotation.ExceptionHandler(TooManyLoginAttemptsException.class)
    ResponseEntity<org.springframework.http.ProblemDetail> tooManyAttempts(TooManyLoginAttemptsException ex) {
        org.springframework.http.ProblemDetail problem = org.springframework.http.ProblemDetail.forStatusAndDetail(
                HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts. Please wait a few minutes and try again.");
        problem.setTitle("Too Many Requests");
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", String.valueOf(ex.retryAfterSeconds()))
                .body(problem);
    }

    @GetMapping("/csrf")
    Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "parameterName", token.getParameterName(),
                "token", token.getToken());
    }

    @PostMapping("/register")
    ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(users.register(request));
    }

    @PostMapping("/login")
    UserResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        // Throws AuthenticationException (-> 401 with one generic message) for unknown user, bad password or disabled account.
        Authentication authentication = authenticationManager.authenticate(UsernamePasswordAuthenticationToken
                .unauthenticated(EmailNormalizer.normalize(request.email()), request.password()));
        // New session id after authentication defeats session fixation.
        sessionStrategy.onAuthentication(authentication, httpRequest, httpResponse);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, httpRequest, httpResponse);
        return users.getProfile(((AccountUserDetails) authentication.getPrincipal()).id());
    }
}
