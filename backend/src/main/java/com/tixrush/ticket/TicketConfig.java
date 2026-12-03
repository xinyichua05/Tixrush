package com.tixrush.ticket;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Turns on tixrush.tickets.* (the QR signing keys). */
@Configuration
@EnableConfigurationProperties(TicketProperties.class)
public class TicketConfig {
}
