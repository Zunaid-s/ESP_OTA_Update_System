package com.juneth.ota_updates_backend.dto.response;

import lombok.Builder;

import java.util.Set;
import java.util.UUID;

@Builder
public record ClaimPairingResponse(
        UUID deviceId,
        String apiKey,
        String deviceName,
        String chipTypeName,
        Set<String> groupNames,
        String mqttBrokerHost,
        int mqttBrokerPort
) {}
