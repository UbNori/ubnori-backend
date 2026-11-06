package com.ubnori.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** {@code @Scheduled} 작업(증명서 파기 등)을 켠다. */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
