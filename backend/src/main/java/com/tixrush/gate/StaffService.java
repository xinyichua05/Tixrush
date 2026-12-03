package com.tixrush.gate;

import com.tixrush.common.ConflictException;
import com.tixrush.common.NotFoundException;
import com.tixrush.user.Role;
import com.tixrush.user.User;
import com.tixrush.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Admins choose who works the gates: an existing account becomes STAFF (and can be turned back).
 * The new role is in the person's NEXT login token, so they log out and in again to see the Gate page.
 */
@Service
public class StaffService {

    public record StaffMember(Long id, String email) {
    }

    private final UserRepository users;

    public StaffService(UserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public List<StaffMember> list() {
        return users.findByRoleOrderByEmail(Role.STAFF).stream().map(u -> new StaffMember(u.getId(), u.getEmail())).toList();
    }

    @Transactional
    public StaffMember add(String email) {
        User user = users.findByEmail(email.trim().toLowerCase())
                .orElseThrow(() -> new NotFoundException("No account with that email. They need to sign up first."));
        if (user.getRole() == Role.ADMIN) {
            throw new ConflictException("That's an admin: admins can already use the gate.");
        }
        if (user.getRole() == Role.STAFF) {
            throw new ConflictException("Already gate staff.");
        }
        users.changeRole(user.getId(), Role.USER, Role.STAFF);
        return new StaffMember(user.getId(), user.getEmail());
    }

    @Transactional
    public void remove(Long userId) {
        if (users.changeRole(userId, Role.STAFF, Role.USER) == 0) {
            throw new NotFoundException("Not a gate staff member.");
        }
    }
}
