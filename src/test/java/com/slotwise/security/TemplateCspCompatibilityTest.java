package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * The Content-Security-Policy forbids inline scripts and event-handler attributes (script-src 'self'). A template that
 * added one would silently stop working in browsers, so the build fails first.
 */
class TemplateCspCompatibilityTest {

    private static final Pattern INLINE_SCRIPT = Pattern.compile("<script(?![^>]*\\ssrc\\s*=)(?![^>]*\\sth:src\\s*=)[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern EVENT_HANDLER = Pattern.compile("\\s(on[a-z]{3,20})\\s*=\\s*[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern JAVASCRIPT_URL = Pattern.compile("(href|src|action)\\s*=\\s*[\"']\\s*javascript:", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTERNAL_RESOURCE = Pattern.compile("(src|href)\\s*=\\s*[\"']https?://(?!www\\.thymeleaf\\.org)", Pattern.CASE_INSENSITIVE);

    @Test
    void noTemplateHasAnInlineScriptEventHandlerJavascriptUrlOrExternalResource() throws Exception {
        List<String> problems = new ArrayList<>();
        Resource[] templates = new PathMatchingResourcePatternResolver().getResources("classpath:templates/**/*.html");
        assertThat(templates.length).as("templates found").isGreaterThan(20);
        for (Resource template : templates) {
            String html = new String(template.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            String name = template.getFilename();
            if (INLINE_SCRIPT.matcher(html).find()) problems.add(name + ": inline <script>");
            if (EVENT_HANDLER.matcher(html).find()) problems.add(name + ": inline event handler");
            if (JAVASCRIPT_URL.matcher(html).find()) problems.add(name + ": javascript: URL");
            if (EXTERNAL_RESOURCE.matcher(html).find()) problems.add(name + ": external resource");
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void thePolicyDoesNotAllowInlineOrRemoteScripts() {
        String policy = SecurityConfig.CONTENT_SECURITY_POLICY;
        String scriptDirective = java.util.Arrays.stream(policy.split(";")).map(String::strip)
                .filter(d -> d.startsWith("script-src")).findFirst().orElseThrow();
        assertThat(scriptDirective).isEqualTo("script-src 'self'");
        assertThat(policy).contains("object-src 'none'", "frame-ancestors 'none'", "base-uri 'self'", "form-action 'self'")
                .doesNotContain("unsafe-eval").doesNotContain("*");
    }
}
