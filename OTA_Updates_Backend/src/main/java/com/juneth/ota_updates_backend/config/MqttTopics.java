package com.juneth.ota_updates_backend.config;

import java.util.UUID;

/**
 * Central MQTT topic definitions for node communication.
 *
 * <p>All outbound update notifications are sent per device on {@code ota/{device_id}/notify}.
 * Group rollouts fan out to each individual compatible node rather than using a shared group topic.</p>
 */
public final class MqttTopics {

    private MqttTopics() {
    }

    public static String deviceNotify(UUID deviceId) {
        return "ota/" + deviceId + "/notify";
    }

    public static String deviceProgress(UUID deviceId) {
        return "ota/" + deviceId + "/progress";
    }
}
