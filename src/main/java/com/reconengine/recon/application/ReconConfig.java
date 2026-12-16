package com.reconengine.recon.application;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ReconConfig {

    /** Background runs block on I/O almost all the time, which is what virtual threads are for. */
    @Bean(destroyMethod = "close")
    ExecutorService reconExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
