package com.juneth.ota_updates_backend.config;

import java.util.Optional;
import java.util.UUID;

/**
 * Central MQTT topic definitions for node communication.
 *
 * <p>All outbound update notifications are sent per device on {@code ota/{device_id}/notify}.
 * Group rollouts fan out to each individual compatible node rather than using a shared group topic.</p>
 */
public final class MqttTopics {

    public static final String PROGRESS_WILDCARD = "ota/+/progress";
    public static final String STATUS_WILDCARD = "ota/+/status";

    private MqttTopics() {
    }

    public static String deviceNotify(UUID deviceId) {
        return "ota/" + deviceId + "/notify";
    }

    public static String deviceProgress(UUID deviceId) {
        return "ota/" + deviceId + "/progress";
    }

    public static String deviceStatus(UUID deviceId) {
        return "ota/" + deviceId + "/status";
    }

    /**
     * Extracts the device UUID from a topic of the form {@code ota/{device_id}/{channel}}.
     * Returns empty if the topic does not have the expected structure or UUID format.
     */
    public static Optional<UUID> extractDeviceId(String topic) {
        if (topic == null || topic.isBlank()) {
            return Optional.empty();
        }
        String[] parts = topic.split("/");
        if (parts.length != 3 || !"ota".equals(parts[0])) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(parts[1]));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public static boolean isProgressTopic(String topic) {
        return topic != null && topic.startsWith("ota/") && topic.endsWith("/progress") && extractDeviceId(topic).isPresent();
    }

    public static boolean isStatusTopic(String topic) {
        return topic != null && topic.startsWith("ota/") && topic.endsWith("/status") && extractDeviceId(topic).isPresent();
    }
}
