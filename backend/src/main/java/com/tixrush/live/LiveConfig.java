package com.tixrush.live;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Subscribes this copy to the live channel. From any copy:
 *   change hints -> this copy's LiveHub (which pushes to its browsers)
 *   pass used    -> a local Spring event, so the Live Rush run hears it if it runs on this copy
 */
@Configuration
@EnableConfigurationProperties(LiveProperties.class)
public class LiveConfig {

    private static final Logger log = LoggerFactory.getLogger(LiveConfig.class);

    @Bean
    RedisMessageListenerContainer liveSubscription(RedisConnectionFactory redis, LiveHub hub, JsonMapper json,
                                                   ApplicationEventPublisher events) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(redis);
        container.addMessageListener((message, pattern) -> {
            try {
                LiveBus.Wire wire = json.readValue(message.getBody(), LiveBus.Wire.class);
                hub.onWire(wire);
                wire.passes().forEach(events::publishEvent);
            } catch (RuntimeException e) {
                log.warn("Ignored a live message that couldn't be read: {}", e.getMessage());
            }
        }, new ChannelTopic(LiveBus.CHANNEL));
        return container;
    }
}
