package com.tixrush.common;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The name of THIS copy of the backend (tixrush.instance-id), e.g. "app-2". With several copies behind a
 * load balancer it shows which one answered: in live streams, logs and metrics.
 */
@Component
public class InstanceName {

    private final String name;

    public InstanceName(@Value("${tixrush.instance-id:local}") String name) {
        this.name = name == null || name.isBlank() ? "local" : name.trim();
    }

    public String get() {
        return name;
    }
}
