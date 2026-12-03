package com.tixrush.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** The email queue, and Resend on or off (decided once at startup by whether RESEND_API_KEY is set). */
@Configuration
@EnableConfigurationProperties(EmailProperties.class)
public class EmailConfig {

    private static final Logger log = LoggerFactory.getLogger(EmailConfig.class);

    @Bean
    Queue emailQueue() {
        return EmailQueues.send();
    }

    @Bean
    Queue emailDeadLetterQueue() {
        return QueueBuilder.durable(EmailQueues.SEND_DLQ).build();
    }

    @Bean
    EmailSender emailSender(EmailProperties props) {
        if (!props.resendOn()) {
            log.info("Email: printed in this console (no RESEND_API_KEY). Sign-up verification: {}",
                    props.verification() ? "on" : "OFF");
            return new LogEmailSender();
        }
        log.info("Email: sent with Resend from {}. Sign-up verification: {}", props.from(),
                props.verification() ? "on" : "OFF");
        return new ResendEmailSender(RestClient.builder(), props.resendApiKey(), props.from());
    }
}
