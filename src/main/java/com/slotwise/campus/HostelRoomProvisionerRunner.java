package com.slotwise.campus;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * The one-shot command line of {@link HostelRoomProvisioner}: exists only with
 * {@code slotwise.campus.hostel-rooms.enabled=true} and {@code slotwise.campus.hostel-rooms.command=provision|inspect}, runs that
 * command and ends the process (see {@code scripts/hostel-rooms.ps1}). A normal start has neither property.
 */
@Component
@ConditionalOnProperty(prefix = "slotwise.campus.hostel-rooms", name = "command")
class HostelRoomProvisionerRunner implements ApplicationRunner {

    private final HostelRoomProvisioner provisioner;
    private final ConfigurableApplicationContext context;
    private final String command;

    HostelRoomProvisionerRunner(HostelRoomProvisioner provisioner, ConfigurableApplicationContext context,
            @Value("${slotwise.campus.hostel-rooms.command}") String command) {
        this.provisioner = provisioner;
        this.context = context;
        this.command = command;
    }

    @Override
    public void run(ApplicationArguments args) {
        int code = 0;
        try {
            switch (command.strip().toLowerCase()) {
                case "provision" -> System.out.println("HOSTELROOMS provision: " + provisioner.provision());
                case "inspect" -> provisioner.inspect().forEach(line -> System.out.println("HOSTELROOMS " + line));
                default -> throw new IllegalArgumentException("Unknown command (use provision or inspect).");
            }
        } catch (RuntimeException ex) {
            System.out.println("HOSTELROOMS failed: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }
}
