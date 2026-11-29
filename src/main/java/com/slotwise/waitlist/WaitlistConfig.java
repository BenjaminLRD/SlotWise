package com.slotwise.waitlist;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables the waitlist settings and the scheduler that drives {@link WaitlistWorker}. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(WaitlistProperties.class)
class WaitlistConfig {
}
