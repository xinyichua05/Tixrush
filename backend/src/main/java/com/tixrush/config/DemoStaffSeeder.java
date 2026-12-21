package com.tixrush.config;

import com.tixrush.user.Role;
import com.tixrush.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the demo gate-staff account on startup (README: "Try the gate scanner"), the same way
 * AdminSeeder creates the admin: one INSERT ... ON CONFLICT DO NOTHING, safe with several copies.
 *
 * Why a public password is fine: STAFF adds only the gate (/api/gate/**) to what any fan can do; it has
 * no admin rights. There is no "change my password" endpoint, and a reset link would go to an address
 * that can't receive mail, so no visitor can lock the others out.
 */
@Component
public class DemoStaffSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoStaffSeeder.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final DemoStaffProperties demoStaff;

    public DemoStaffSeeder(UserRepository userRepository, PasswordEncoder passwordEncoder,
                           DemoStaffProperties demoStaff) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.demoStaff = demoStaff;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (demoStaff.email() == null || demoStaff.email().isBlank()
                || demoStaff.password() == null || demoStaff.password().isBlank()) {
            return; // turned off
        }
        String email = demoStaff.email().trim().toLowerCase();
        if (userRepository.existsByEmail(email)) {
            return;
        }
        if (userRepository.insertIfAbsent(email, passwordEncoder.encode(demoStaff.password()), Role.STAFF.name()) == 1) {
            log.info("Created demo gate staff account {}", email);
        }
    }
}
