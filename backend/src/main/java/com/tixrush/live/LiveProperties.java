package com.tixrush.live;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * tixrush.live.*: the live seat map / "N left" stream.
 *
 * @param publishEvery    how often this copy sends its collected "something changed" hints to Redis (one
 *                        PUBLISH for all of them, so a rush doesn't become thousands of Redis commands)
 * @param flushEvery      how often this copy reads the changed numbers and pushes them to its browsers
 * @param heartbeatEvery  an empty comment line this often, so proxies don't close a quiet stream
 * @param maxConnections  open streams per copy; more = 503 and the browser keeps polling instead
 * @param streamTimeout   a stream is closed after this long; the browser reconnects by itself
 */
@ConfigurationProperties("tixrush.live")
public record LiveProperties(@DefaultValue("100ms") Duration publishEvery,
                             @DefaultValue("250ms") Duration flushEvery,
                             @DefaultValue("20s") Duration heartbeatEvery,
                             @DefaultValue("2000") int maxConnections,
                             @DefaultValue("30m") Duration streamTimeout) {
}
