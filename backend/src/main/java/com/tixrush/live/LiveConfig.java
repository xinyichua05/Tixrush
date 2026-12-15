package com.tixrush.live;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import tools.jackson.databind.json.JsonMapper;

/** Subscribes this copy to the live channel: every hint from any copy goes to this copy's LiveHub. */
@Configuration
@EnableConfigurationProperties(LiveProperties.class)
public class LiveConfig {

    private static final Logger log = LoggerFactory.getLogger(LiveConfig.class);

    @Bean
    RedisMessageListenerContainer liveSubscription(RedisConnectionFactory redis, LiveHub hub, JsonMapper json) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(redis);
        container.addMessageListener((message, pattern) -> {
            try {
                hub.onWire(json.readValue(message.getBody(), LiveBus.Wire.class));
            } catch (RuntimeException e) {
                log.warn("Ignored a live message that couldn't be read: {}", e.getMessage());
            }
        }, new ChannelTopic(LiveBus.CHANNEL));
        return container;
    }
}
