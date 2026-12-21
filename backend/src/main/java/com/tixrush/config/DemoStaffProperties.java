package com.tixrush.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * A public gate-staff login so visitors of the demo can try the gate scanner (DemoStaffSeeder).
 * Public on purpose: STAFF can only check tickets at /gate. A blank password = no demo account.
 */
@ConfigurationProperties(prefix = "tixrush.demo-staff")
public record DemoStaffProperties(String email, String password) {
}
