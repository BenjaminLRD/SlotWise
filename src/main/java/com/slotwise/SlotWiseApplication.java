package com.slotwise;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of the SlotWise modular monolith.
 *
 * <p>Functional areas live in sibling packages ({@code identity}, {@code organization},
 * {@code resource}, {@code reservation}, {@code waitlist}, {@code notification},
 * {@code analytics}, {@code security}, {@code common}). Each package owns its controllers,
 * services, repositories, entities and DTOs.
 */
@SpringBootApplication
public class SlotWiseApplication {

    public static void main(String[] args) {
        SpringApplication.run(SlotWiseApplication.class, args);
    }
}
