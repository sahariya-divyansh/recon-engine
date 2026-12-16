package com.reconengine.shared.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Background workers can be switched off, e.g. in tests that drive each worker by hand. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "recon.workers.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {}
