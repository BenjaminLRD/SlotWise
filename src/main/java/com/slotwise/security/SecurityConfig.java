package com.slotwise.security;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.access.RequestMatcherDelegatingAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import com.slotwise.identity.UserRepository;

import jakarta.servlet.http.HttpServletResponse;

/**
 * The single HTTP security configuration.
 *
 * <ul>
 *   <li>One mechanism: server-side session (cookie {@code SLOTWISE_SESSION}). Browser form login at
 *       {@code /login}; the JSON equivalent at {@code /api/v1/auth/login} produces the same session.</li>
 *   <li>CSRF protection is enabled for every state-changing request, browser or API.</li>
 *   <li>URL rules only separate public from authenticated. Which <em>organization</em> data a user may touch
 *       is decided in the service layer with {@code @PreAuthorize("@orgAccess...")}.</li>
 *   <li>Unauthenticated: {@code /api/**} gets a 401 problem document, browser routes are redirected to the
 *       login page. Forbidden: 403 JSON for the API, the error page for browsers.</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final String[] PUBLIC_PATHS = {
            "/", "/error", "/login", "/register",
            "/css/**", "/js/**", "/images/**", "/webjars/**", "/favicon.ico",
            "/actuator/health", "/actuator/health/**",
            "/api/v1/auth/**",
            "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html"
    };

    /**
     * Content-Security-Policy. Every script and stylesheet is served from this origin (Bootstrap comes from a webjar,
     * there is no CDN), no template has an inline script or event handler, so scripts need no 'unsafe-inline': injected
     * markup cannot run script. Styles keep 'unsafe-inline' only because a few templates use style attributes (chart
     * bars). {@code TemplateCspCompatibilityTest} fails the build if a template adds an inline script or handler.
     */
    static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; font-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; "
            + "form-action 'self'; frame-ancestors 'none'";

    /** BCrypt wrapped in a delegating encoder so hashes carry an algorithm id and can be upgraded later. */
    @Bean
    PasswordEncoder passwordEncoder(@Value("${slotwise.security.bcrypt-strength:12}") int strength) {
        return new DelegatingPasswordEncoder("bcrypt", Map.of("bcrypt", new BCryptPasswordEncoder(strength)));
    }

    /**
     * The one authentication manager, used by the browser form and by the JSON login alike, with the sign-in throttle in
     * front of the real checks.
     */
    @Bean
    AuthenticationManager authenticationManager(AuthenticationConfiguration configuration, LoginThrottle throttle) throws Exception {
        return new ThrottlingAuthenticationManager(configuration.getAuthenticationManager(), throttle);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, UserRepository users, AuthenticationManager authenticationManager)
            throws Exception {
        PathPatternRequestMatcher.Builder paths = PathPatternRequestMatcher.withDefaults();
        RequestMatcher api = paths.matcher("/api/**");

        LinkedHashMap<RequestMatcher, AccessDeniedHandler> deniedHandlers = new LinkedHashMap<>();
        deniedHandlers.put(api, SecurityConfig::writeForbidden);
        AccessDeniedHandler accessDeniedHandler =
                new RequestMatcherDelegatingAccessDeniedHandler(deniedHandlers, new AccessDeniedHandlerImpl());

        // API callers get a 401 problem document; everything else is sent to the login page.
        LinkedHashMap<RequestMatcher, AuthenticationEntryPoint> entryPoints = new LinkedHashMap<>();
        entryPoints.put(api, SecurityConfig::writeUnauthorized);
        DelegatingAuthenticationEntryPoint entryPoint = new DelegatingAuthenticationEntryPoint(entryPoints);
        entryPoint.setDefaultEntryPoint(new LoginUrlAuthenticationEntryPoint("/login"));

        http
                .authenticationManager(authenticationManager)
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .permissionsPolicyHeader(permissions -> permissions
                                .policy("camera=(), microphone=(), geolocation=(), payment=(), usb=()")))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .requestMatchers("/actuator/**").denyAll()
                        .anyRequest().authenticated())
                // The container's /error dispatch must not demand a second CSRF token.
                .csrf(csrf -> csrf.ignoringRequestMatchers("/error"))
                .formLogin(form -> form
                        .loginPage("/login")
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .defaultSuccessUrl("/dashboard", true)
                        .failureHandler((request, response, exception) -> {
                            // one generic page for every failure; a throttled attempt only says "wait", never why or for whom
                            boolean throttled = exception instanceof TooManyLoginAttemptsException;
                            if (throttled) {
                                response.setHeader("Retry-After", String.valueOf(((TooManyLoginAttemptsException) exception).retryAfterSeconds()));
                            }
                            response.sendRedirect(request.getContextPath() + (throttled ? "/login?throttled" : "/login?error"));
                        }))
                .logout(logout -> logout
                        .logoutRequestMatcher(new OrRequestMatcher(
                                paths.matcher(HttpMethod.POST, "/logout"),
                                paths.matcher(HttpMethod.POST, "/api/v1/auth/logout")))
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("SLOTWISE_SESSION")
                        .logoutSuccessHandler((request, response, authentication) -> {
                            if (api.matches(request)) {
                                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
                            } else {
                                response.sendRedirect(request.getContextPath() + "/login?logout");
                            }
                        }))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterAfter(new ActiveAccountFilter(users), SecurityContextHolderFilter.class);
        return http.build();
    }

    private static void writeUnauthorized(jakarta.servlet.http.HttpServletRequest request,
            HttpServletResponse response, org.springframework.security.core.AuthenticationException exception)
            throws IOException {
        writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized", "Authentication is required.");
    }

    private static void writeForbidden(jakarta.servlet.http.HttpServletRequest request, HttpServletResponse response,
            org.springframework.security.access.AccessDeniedException exception) throws IOException {
        writeProblem(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden",
                "You do not have permission to perform this action.");
    }

    private static void writeProblem(HttpServletResponse response, int status, String title, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title + "\",\"status\":" + status
                + ",\"detail\":\"" + detail + "\"}");
    }
}
