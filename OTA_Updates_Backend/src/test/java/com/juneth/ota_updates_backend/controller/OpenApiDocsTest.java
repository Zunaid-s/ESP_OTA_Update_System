package com.juneth.ota_updates_backend.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.mqtt.enabled=false")
class OpenApiDocsTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("GET /v3/api-docs is publicly accessible and documents key endpoints & security schemes")
    void shouldExposeOpenApiSpec() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title", is("ESP32 OTA Updates Backend API")))
                .andExpect(jsonPath("$.components.securitySchemes.sessionAuth.name", is("JSESSIONID")))
                .andExpect(jsonPath("$.components.securitySchemes.deviceApiKey.name", is("X-Device-Api-Key")))
                .andExpect(jsonPath("$.paths['/api/auth/login']").exists())
                .andExpect(jsonPath("$.paths['/api/devices']").exists())
                .andExpect(jsonPath("$.paths['/api/firmware/upload']").exists())
                .andExpect(jsonPath("$.paths['/api/update-assignments']").exists())
                .andExpect(jsonPath("$.paths['/api/pairing/initiate']").exists())
                .andExpect(jsonPath("$.paths['/api/pairing/claim']").exists())
                .andExpect(jsonPath("$.paths['/api/nodes/check-for-update']").exists())
                .andExpect(jsonPath("$.paths['/api/nodes/firmware/{firmwareId}/download']").exists())
                .andExpect(jsonPath("$.paths['/api/nodes/update-progress']").exists());
    }

    @Test
    @DisplayName("GET /swagger-ui.html is publicly accessible")
    void shouldExposeSwaggerUi() throws Exception {
        mockMvc.perform(get("/swagger-ui.html"))
                .andExpect(status().is3xxRedirection());
    }
}
