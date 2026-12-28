package com.juneth.ota_updates_backend.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String SCHEME_SESSION = "sessionAuth";
    public static final String SCHEME_DEVICE_API_KEY = "deviceApiKey";

    @Bean
    public OpenAPI otaUpdatesOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("ESP32 OTA Updates Backend API")
                        .version("1.0.0")
                        .description("""
                                Centralized backend for ESP32 Over-The-Air firmware updates.

                                **Authentication:**
                                - Admin endpoints (`/api/**` except `/api/auth/login`, `/api/auth/logout`, `/api/pairing/claim`, and `/api/nodes/**`) use a 24h `JSESSIONID` session cookie obtained from `POST /api/auth/login`.
                                - Node endpoints (`/api/nodes/**`) authenticate via the `X-Device-Api-Key` header.
                                - Pairing claim (`POST /api/pairing/claim`) authenticates via short-lived 8-character alphanumeric `tempId`.

                                **Realtime Channels:**
                                - MQTT: outbound `ota/{device_id}/notify`, inbound `ota/{device_id}/progress` & `ota/{device_id}/status` (QoS 1).
                                - WebSocket (STOMP): `/ws` and `/ws-sockjs` (requires `ROLE_ADMIN` session); topics `/topic/updates`, `/topic/devices/{deviceId}`, `/topic/assignments/{assignmentId}`, `/topic/pairing/{tempId}`.
                                """))
                .components(new Components()
                        .addSecuritySchemes(SCHEME_SESSION, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE)
                                .name("JSESSIONID")
                                .description("24-hour session cookie returned by POST /api/auth/login"))
                        .addSecuritySchemes(SCHEME_DEVICE_API_KEY, new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .name("X-Device-Api-Key")
                                .description("Per-device secret API key issued during registration or pairing")));
    }
}
