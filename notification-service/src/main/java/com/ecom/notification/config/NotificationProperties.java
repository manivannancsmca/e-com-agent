package com.ecom.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code notification} (see application.yml).
 *
 * @param pageSize how many notifications one GET returns, newest first
 * @param channels which delivery channels are switched on
 */
@ConfigurationProperties("notification")
public record NotificationProperties(@DefaultValue("50") int pageSize, @DefaultValue Channels channels) {

    /** @param logEnabled write one log line per notification (without its text) */
    public record Channels(@DefaultValue("true") boolean logEnabled) {
    }
}
