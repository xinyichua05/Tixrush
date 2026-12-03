package com.tixrush.gate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Admin only (under /api/admin/**):
 *   GET    /api/admin/staff          -> everyone who can scan at the gates
 *   POST   /api/admin/staff {email}  -> make an existing account gate staff (201)
 *   DELETE /api/admin/staff/{userId} -> back to a normal user (204)
 */
@RestController
@RequestMapping("/api/admin/staff")
public class StaffController {

    public record AddStaffRequest(@NotBlank @Email String email) {
    }

    private final StaffService staffService;

    public StaffController(StaffService staffService) {
        this.staffService = staffService;
    }

    @GetMapping
    public List<StaffService.StaffMember> list() {
        return staffService.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public StaffService.StaffMember add(@Valid @RequestBody AddStaffRequest request) {
        return staffService.add(request.email());
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable Long userId) {
        staffService.remove(userId);
    }
}
