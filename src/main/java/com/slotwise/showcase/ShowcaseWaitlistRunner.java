package com.slotwise.showcase;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * The one-shot command line for the showcase generator. It exists only when <b>both</b>
 * {@code slotwise.showcase.waitlist.enabled=true} and {@code slotwise.showcase.waitlist.command} are given, performs that
 * single command ({@code generate}, {@code inspect} or {@code cleanup}) and then ends the process. It is meant for a separate,
 * short-lived JVM (see {@code scripts/showcase-waitlist.ps1}); a normal start never has these properties.
 */
@Component
@ConditionalOnProperty(prefix = "slotwise.showcase.waitlist", name = "command")
class ShowcaseWaitlistRunner implements ApplicationRunner {

    private final ShowcaseWaitlistGenerator generator;
    private final ConfigurableApplicationContext context;
    private final String command;
    private final String confirm;

    ShowcaseWaitlistRunner(ShowcaseWaitlistGenerator generator, ConfigurableApplicationContext context,
            @Value("${slotwise.showcase.waitlist.command}") String command,
            @Value("${slotwise.showcase.waitlist.confirm:}") String confirm) {
        this.generator = generator;
        this.context = context;
        this.command = command;
        this.confirm = confirm;
    }

    @Override
    public void run(ApplicationArguments args) {
        int code = 0;
        try {
            switch (command.strip().toLowerCase()) {
                case "generate" -> System.out.println("SHOWCASE generate: " + generator.generate());
                case "preview" -> generator.preview().forEach(line -> System.out.println("SHOWCASE " + line));
                case "inspect" -> generator.inspect().forEach(line -> System.out.println("SHOWCASE " + line));
                case "cleanup" -> System.out.println("SHOWCASE cleanup: " + generator.cleanup(confirm));
                default -> throw new IllegalArgumentException("Unknown command (use preview, generate, inspect or cleanup).");
            }
        } catch (RuntimeException ex) {
            System.out.println("SHOWCASE failed: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }
}
