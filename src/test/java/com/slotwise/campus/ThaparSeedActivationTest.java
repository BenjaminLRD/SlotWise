package com.slotwise.campus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.slotwise.identity.UserRepository;
import com.slotwise.organization.OrganizationMemberRepository;
import com.slotwise.organization.OrganizationRepository;
import com.slotwise.reservation.ReservationPolicyRepository;
import com.slotwise.resource.ManagerAssignmentRepository;
import com.slotwise.resource.ResourceRepository;
import com.slotwise.resource.ScheduleRepository;

/**
 * The Thapar demonstration seed is explicit opt-in: the only switch is {@code slotwise.campus.thapar-demo.enabled=true}.
 * These tests pin that nothing else (an unset property, a false one, the earlier property name, any shipped
 * configuration file, the Docker and CI files) can create the seeder or its start-up runner.
 */
class ThaparSeedActivationTest {

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withUserConfiguration(ThaparDemoSeeder.class, ThaparDemoSeedRunner.class)
                .withBean(OrganizationRepository.class, () -> mock(OrganizationRepository.class))
                .withBean(OrganizationMemberRepository.class, () -> mock(OrganizationMemberRepository.class))
                .withBean(UserRepository.class, () -> mock(UserRepository.class))
                .withBean(ResourceRepository.class, () -> mock(ResourceRepository.class))
                .withBean(ScheduleRepository.class, () -> mock(ScheduleRepository.class))
                .withBean(ReservationPolicyRepository.class, () -> mock(ReservationPolicyRepository.class))
                .withBean(ManagerAssignmentRepository.class, () -> mock(ManagerAssignmentRepository.class))
                .withBean(PasswordEncoder.class, () -> mock(PasswordEncoder.class));
    }

    @Test
    void withoutTheSwitchNeitherTheSeederNorTheRunnerExists() {
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ThaparDemoSeeder.class).doesNotHaveBean(ThaparDemoSeedRunner.class);
        });
    }

    @Test
    void falseOrAnythingButTrueDoesNotEnableIt() {
        for (String value : List.of("false", "FALSE", "no", "1", "yes", "")) {
            runner().withPropertyValues("slotwise.campus.thapar-demo.enabled=" + value).run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean(ThaparDemoSeeder.class).doesNotHaveBean(ThaparDemoSeedRunner.class);
            });
        }
    }

    @Test
    void theEarlierPropertyNamesAndRelatedSettingsDoNotEnableIt() {
        runner().withPropertyValues("slotwise.demo.thapar.seed=true", "slotwise.campus.thapar-demo.password=x",
                "slotwise.campus.thapar-demo.admin-email=a@b.test", "slotwise.campus.enabled=true").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ThaparDemoSeeder.class).doesNotHaveBean(ThaparDemoSeedRunner.class);
                });
    }

    @Test
    void onlyTheExplicitPropertyTrueCreatesTheSeederAndTheRunner() {
        runner().withPropertyValues("slotwise.campus.thapar-demo.enabled=true", "slotwise.campus.thapar-demo.password=an-explicit-test-password").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ThaparDemoSeeder.class).hasSingleBean(ThaparDemoSeedRunner.class);
        });
    }

    @Test
    void enablingTheSeedWithoutAPasswordFailsSafelyAndClearlyAndNeverFallsBackToAKnownOne() {
        for (String blank : List.of("", "   ")) {
            runner().withPropertyValues("slotwise.campus.thapar-demo.enabled=true", "slotwise.campus.thapar-demo.password=" + blank).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class)
                        .rootCause().hasMessageContaining("SLOTWISE_CAMPUS_THAPAR_DEMO_PASSWORD").hasMessageContaining("no default");
            });
        }
        runner().withPropertyValues("slotwise.campus.thapar-demo.enabled=true").run(context -> {          // property absent altogether
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("no password is configured");
        });
    }

    @Test
    void aTooShortOrTooLongPasswordIsRefusedWithoutEchoingIt() {
        for (String bad : List.of("short", "x".repeat(73))) {
            runner().withPropertyValues("slotwise.campus.thapar-demo.enabled=true", "slotwise.campus.thapar-demo.password=" + bad).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("10 characters").hasMessageNotContaining(bad);
            });
        }
        assertThat(ThaparDemoSeeder.requirePassword("exactly-ten")).isEqualTo("exactly-ten");
    }

    @Test
    void theSeedSourceAndScriptsContainNoBuiltInPassword() throws IOException {
        assertThat(Files.readString(Path.of("src/main/java/com/slotwise/campus/ThaparDemoSeeder.java"))).doesNotContain("demo-passphrase");
        String script = Files.readString(Path.of("scripts/demo-seed.ps1"));
        assertThat(script).doesNotContain("demo-passphrase").contains("SLOTWISE_DEMO_PASSWORD").contains("No demo password supplied");
        assertThat(script).doesNotContainPattern("\\$Password\\s*=\\s*'[^']+'");   // no literal default for the parameter
    }

    @Test
    void theSeedScriptRefusesToRunWithoutAPasswordAndNeverContactsTheApplication() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase().contains("win"), "PowerShell run needs Windows PowerShell");
        ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                Path.of("scripts/demo-seed.ps1").toAbsolutePath().toString(), "-BaseUrl", "http://127.0.0.1:1");
        pb.environment().remove("SLOTWISE_DEMO_PASSWORD");
        pb.redirectErrorStream(true);
        Process process = pb.start();
        String output = new String(process.getInputStream().readAllBytes());
        assertThat(process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(output).isNotZero();
        assertThat(output).contains("No demo password supplied").contains("SLOTWISE_DEMO_PASSWORD");
        assertThat(output).as("it stopped before any request").doesNotContain("Connect").doesNotContain("Unable to connect");
        // too short is refused too (a supplied value), still before any request
        ProcessBuilder shortPw = new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File",
                Path.of("scripts/demo-seed.ps1").toAbsolutePath().toString(), "-BaseUrl", "http://127.0.0.1:1", "-Password", "tiny");
        shortPw.redirectErrorStream(true);
        Process p2 = shortPw.start();
        String out2 = new String(p2.getInputStream().readAllBytes());
        assertThat(p2.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(p2.exitValue()).isNotZero();
        assertThat(out2).contains("at least 10 characters").doesNotContain("tiny'");
    }

    @Test
    void noShippedConfigurationFileEnablesIt() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        for (String file : List.of("application.yml", "application-dev.yml", "application-prod.yml", "application-test.yml")) {
            ClassPathResource resource = new ClassPathResource(file);
            assertThat(resource.exists()).as(file).isTrue();
            for (PropertySource<?> source : loader.load(file, resource)) {
                Object value = source.getProperty("slotwise.campus.thapar-demo.enabled");
                if (value != null) {
                    // a literal true is forbidden; the only allowed forms are false or the false-by-default environment placeholder
                    assertThat(value.toString()).as(file).isIn("false", "${SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED:false}");
                }
            }
        }
        // the base file states the default explicitly, so it is visible in one place
        PropertySource<?> base = loader.load("application.yml", new ClassPathResource("application.yml")).get(0);
        assertThat(base.getProperty("slotwise.campus.thapar-demo.enabled")).hasToString("${SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED:false}");
        assertThat(loader.load("application-prod.yml", new ClassPathResource("application-prod.yml")).get(0)
                .getProperty("slotwise.campus.thapar-demo.enabled")).isEqualTo(false);
    }

    @Test
    void deploymentAndCiFilesNeverMentionTheSeed() throws IOException {
        List<Path> files = new java.util.ArrayList<>();
        for (String name : List.of("Dockerfile", "docker-compose.yml", "docker-compose.prod.yml", ".env.example", ".dockerignore")) {
            Path p = Path.of(name);
            if (Files.exists(p)) {
                files.add(p);
            }
        }
        Path workflows = Path.of(".github", "workflows");
        if (Files.isDirectory(workflows)) {
            try (Stream<Path> list = Files.list(workflows)) {
                list.forEach(files::add);
            }
        }
        for (String script : List.of("scripts/local-demo.ps1", "scripts/demo-seed.ps1", "scripts/smoke.sh", "scripts/init-env.ps1", "scripts/init-env.sh")) {
            if (Files.exists(Path.of(script))) {
                files.add(Path.of(script));
            }
        }
        assertThat(files).as("files inspected").isNotEmpty();
        for (Path file : files) {
            assertThat(Files.readString(file).toLowerCase()).as(file.toString()).doesNotContain("thapar");
        }
    }
}
