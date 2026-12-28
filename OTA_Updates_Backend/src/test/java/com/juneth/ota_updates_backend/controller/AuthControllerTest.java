package com.juneth.ota_updates_backend.controller;

import com.juneth.ota_updates_backend.dto.request.LoginRequest;
import com.juneth.ota_updates_backend.entity.AdminUser;
import com.juneth.ota_updates_backend.repository.AdminUserRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "app.mqtt.enabled=false")
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AdminUserRepository adminUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setup() {
        if (!adminUserRepository.existsByUsername("testadmin")) {
            adminUserRepository.saveAndFlush(AdminUser.builder()
                    .username("testadmin")
                    .passwordHash(passwordEncoder.encode("secret123"))
                    .role("ADMIN")
                    .enabled(true)
                    .build());
        }
    }

    @Test
    @DisplayName("Unauthenticated requests to admin endpoints and /api/auth/me return 401 JSON")
    void shouldRejectUnauthenticatedAdminRequests() throws Exception {
        mockMvc.perform(get("/api/devices"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.message", is("Authentication required")));

        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)));

        mockMvc.perform(get("/api/pairing"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/ws"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Public health, pairing claim, and node API routes remain accessible without admin session")
    void shouldAllowPublicAndNodeEndpointsWithoutSession() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());

        // /api/nodes/** passes Spring Security and is authenticated by X-Device-Api-Key (401 from controller)
        mockMvc.perform(get("/api/nodes/check-for-update"))
                .andExpect(status().isUnauthorized());

        // /api/pairing/claim passes Spring Security (404 for unknown tempId, not 401)
        mockMvc.perform(post("/api/pairing/claim")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"tempId\":\"ZZZZ9999\",\"macAddress\":\"AA:BB:CC:DD:EE:FF\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Login creates session, grants access to admin endpoints and /me, and logout invalidates it")
    void shouldLoginAccessProtectedAndLogout() throws Exception {
        LoginRequest loginReq = LoginRequest.builder()
                .username("testadmin")
                .password("secret123")
                .build();

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username", is("testadmin")))
                .andExpect(jsonPath("$.role", is("ROLE_ADMIN")))
                .andExpect(jsonPath("$.authenticated", is(true)))
                .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        assertThat(session).isNotNull();

        Cookie xsrfCookie = loginResult.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();
        assertThat(xsrfCookie.getValue()).isNotBlank();

        mockMvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username", is("testadmin")));

        mockMvc.perform(get("/api/chip-types").session(session))
                .andExpect(status().isOk());

        // Logout without CSRF token must be rejected with 403
        mockMvc.perform(post("/api/auth/logout").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        // Logout with matching cookie + X-XSRF-TOKEN header succeeds and invalidates session
        mockMvc.perform(post("/api/auth/logout")
                        .session(session)
                        .cookie(xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue()))
                .andExpect(status().isOk());

        assertThat(session.isInvalid()).isTrue();

        mockMvc.perform(get("/api/chip-types"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /api/auth/csrf issues XSRF-TOKEN cookie and mutating admin requests enforce it")
    void shouldEnforceCsrfOnMutatingAdminRequests() throws Exception {
        MvcResult csrfResult = mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.headerName", is("X-XSRF-TOKEN")))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        Cookie xsrfCookie = csrfResult.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();

        LoginRequest loginReq = LoginRequest.builder()
                .username("testadmin")
                .password("secret123")
                .build();

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isOk())
                .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        Cookie sessionXsrf = loginResult.getResponse().getCookie("XSRF-TOKEN");
        assertThat(session).isNotNull();
        assertThat(sessionXsrf).isNotNull();

        String payload = """
                {"name":"ESP32-CSRF-TEST","description":"csrf test board","flashSize":4194304}
                """;

        // Missing CSRF header -> 403
        mockMvc.perform(post("/api/chip-types")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        // Mismatched CSRF header -> 403
        mockMvc.perform(post("/api/chip-types")
                        .session(session)
                        .cookie(sessionXsrf)
                        .header("X-XSRF-TOKEN", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status", is(403)));

        // Matching cookie + X-XSRF-TOKEN header -> 201
        mockMvc.perform(post("/api/chip-types")
                        .session(session)
                        .cookie(sessionXsrf)
                        .header("X-XSRF-TOKEN", sessionXsrf.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name", is("ESP32-CSRF-TEST")));
    }

    @Test
    @DisplayName("Login with invalid credentials returns 401 JSON")
    void shouldRejectInvalidCredentials() throws Exception {
        LoginRequest badReq = LoginRequest.builder()
                .username("testadmin")
                .password("wrong-password")
                .build();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badReq)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.message", is("Invalid username or password")));
    }
}
