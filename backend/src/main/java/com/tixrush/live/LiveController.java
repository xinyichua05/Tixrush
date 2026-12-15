package com.tixrush.live;

import com.tixrush.event.EventRepository;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * GET /api/events/{eventId}/live: a Server-Sent Events stream with the event's live seat map and
 * "N left" numbers (see LiveHub for the messages). Public, like the event page itself.
 *
 * Why SSE and not WebSockets: the news only flows one way (server -> browser), SSE is plain HTTP
 * (works through every proxy and load balancer), and the browser's EventSource reconnects by itself.
 *
 *   404  no such event
 *   503  this copy has too many open streams: the browser keeps polling instead
 */
@RestController
public class LiveController {

    private final LiveHub hub;
    private final EventRepository eventRepository;

    public LiveController(LiveHub hub, EventRepository eventRepository) {
        this.hub = hub;
        this.eventRepository = eventRepository;
    }

    @GetMapping(path = "/api/events/{eventId}/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> live(@PathVariable Long eventId) {
        if (!eventRepository.existsById(eventId)) {
            return ResponseEntity.notFound().build();
        }
        return hub.open(eventId)
                .map(stream -> ResponseEntity.ok()
                        .cacheControl(CacheControl.noStore())
                        .header("X-Accel-Buffering", "no") // nginx: pass each message on at once
                        .body(stream))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "30").build());
    }
}
