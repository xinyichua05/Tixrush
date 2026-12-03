package com.tixrush.gate;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Gate staff and admins only (SecurityConfig: /api/gate/**):
 *   GET  /api/gate/events               -> the shows you can scan for
 *   GET  /api/gate/events/{id}/stats    -> {issued, admitted}
 *   POST /api/gate/scan {payload, eventId, gate} -> 200 with result ADMITTED / ALREADY_USED / WRONG_EVENT / VOID / INVALID
 *
 * A "no" at the door is still a successful scan, so every result is a 200: the result field says what to show.
 */
@RestController
@RequestMapping("/api/gate")
public class GateController {

    public record ScanRequest(@NotBlank @Size(max = 300) String payload,
                              @NotNull Long eventId,
                              @NotBlank @Size(max = 40) String gate) {
    }

    private final GateService gateService;

    public GateController(GateService gateService) {
        this.gateService = gateService;
    }

    @GetMapping("/events")
    public List<GateService.GateEvent> events() {
        return gateService.events();
    }

    @GetMapping("/events/{eventId}/stats")
    public GateService.GateStats stats(@PathVariable long eventId) {
        return gateService.stats(eventId);
    }

    @PostMapping("/scan")
    public GateService.ScanResponse scan(@Valid @RequestBody ScanRequest request, @AuthenticationPrincipal Jwt jwt) {
        return gateService.scan(request.payload(), request.eventId(), request.gate(), Long.valueOf(jwt.getSubject()));
    }
}
