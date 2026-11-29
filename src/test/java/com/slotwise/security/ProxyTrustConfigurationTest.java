package com.slotwise.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * The production defaults for "who may tell us the real client address". They cannot be exercised through the test
 * profile, so they are pinned here: forwarded headers are processed (otherwise every client of the documented reverse
 * proxy would share the proxy's address and one allowance in the sign-in throttle), but only for a narrow set of peers.
 */
class ProxyTrustConfigurationTest {

    private static final Pattern DEFAULT_IN_PLACEHOLDER = Pattern.compile("\\$\\{SLOTWISE_TRUSTED_PROXIES:-?(.*)}$");

    private static String regexFrom(String placeholder) {
        Matcher matcher = DEFAULT_IN_PLACEHOLDER.matcher(placeholder.strip().replaceAll("^'|'$", ""));
        assertThat(matcher.matches()).as("a ${SLOTWISE_TRUSTED_PROXIES:default} placeholder: " + placeholder).isTrue();
        return matcher.group(1);
    }

    private static boolean trusts(String regex, String peer) {
        return Pattern.matches(regex, peer); // Tomcat's RemoteIpValve matches the whole textual address
    }

    @Test
    void theProductionProfileProcessesForwardedHeadersOnlyForLoopbackByDefault() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("prod", new ClassPathResource("application-prod.yml"));
        PropertySource<?> prod = sources.get(0);

        assertThat(prod.getProperty("server.forward-headers-strategy")).isEqualTo("native");
        String regex = regexFrom((String) prod.getProperty("server.tomcat.remoteip.internal-proxies"));
        assertThat(trusts(regex, "127.0.0.1")).isTrue();
        assertThat(trusts(regex, "::1")).isTrue();
        assertThat(trusts(regex, "0:0:0:0:0:0:0:1")).isTrue();
        for (String stranger : new String[] { "10.0.0.5", "192.168.1.10", "172.18.0.1", "203.0.113.7", "198.51.100.1", "1270.0.0.1", "127.0.0.12" }) {
            assertThat(trusts(regex, stranger)).as(stranger + " must not be trusted by default").isFalse();
        }
    }

    @Test
    void theComposeStackTrustsLoopbackAndOnlyTheDockerBridgeGateway() throws Exception {
        String compose = Files.readString(Path.of("docker-compose.prod.yml"), StandardCharsets.UTF_8);
        Matcher line = Pattern.compile("(?m)^\\s*SLOTWISE_TRUSTED_PROXIES:\\s*(.+)$").matcher(compose);
        assertThat(line.find()).as("SLOTWISE_TRUSTED_PROXIES is set for the app service").isTrue();
        String regex = regexFrom(line.group(1).replaceFirst("^\\$\\{SLOTWISE_TRUSTED_PROXIES:-", "\\${SLOTWISE_TRUSTED_PROXIES:-"));

        for (String gateway : new String[] { "127.0.0.1", "::1", "172.17.0.1", "172.18.0.1", "172.31.255.1", "172.16.4.1" }) {
            assertThat(trusts(regex, gateway)).as(gateway + " is the host as the container sees it").isTrue();
        }
        for (String other : new String[] { "172.18.0.5", "172.32.0.1", "172.15.0.1", "10.0.0.1", "192.168.0.1", "203.0.113.7", "8.8.8.8", "172.18.0.15" }) {
            assertThat(trusts(regex, other)).as(other + " must not be trusted").isFalse();
        }
    }

    @Test
    void theEnvironmentTemplateDocumentsTheVariable() throws Exception {
        assertThat(Files.readString(Path.of(".env.example"), StandardCharsets.UTF_8)).contains("SLOTWISE_TRUSTED_PROXIES");
    }
}
