package com.cinetix.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = SecurityAutoConfigurationTest.TestApp.class, properties = {
    "cinetix.security.public-paths=GET /api/catalog/**, /ws/**",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:1/certs"
})
@AutoConfigureMockMvc
class SecurityAutoConfigurationTest {

    static final UUID ALICE = UUID.randomUUID();
    static final UUID BOB = UUID.randomUUID();

    @Autowired MockMvc mvc;

    @Test
    void declaredPublicPath_needsNoToken() throws Exception {
        mvc.perform(get("/api/catalog/movies")).andExpect(status().isOk());
    }

    @Test
    void publicPathIsMethodSpecific() throws Exception {
        mvc.perform(post("/api/catalog/movies")).andExpect(status().isUnauthorized());
    }

    @Test
    void publicPathWithoutMethod_allowsAnyMethod() throws Exception {
        mvc.perform(get("/ws/info")).andExpect(status().isOk());
        mvc.perform(post("/ws/info")).andExpect(status().isOk());
    }

    @Test
    void otherGet_isNoLongerPublic() throws Exception {
        // /api/ping does not read the principal, so only the filter chain can produce this 401.
        mvc.perform(get("/api/ping")).andExpect(status().isUnauthorized());
    }

    @Test
    void healthIsAlwaysPublic() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
    }

    @Test
    void authenticatedRequest_seesItsOwnId() throws Exception {
        mvc.perform(get("/api/me").with(user(ALICE)))
            .andExpect(status().isOk())
            .andExpect(content().string(ALICE.toString()));
    }

    @Test
    void realmRoleGrantsAccess() throws Exception {
        mvc.perform(get("/api/admin").with(user(ALICE, "ADMIN"))).andExpect(status().isOk());
    }

    @Test
    void missingRole_is403InApiFormat_notSwallowedAs500() throws Exception {
        mvc.perform(get("/api/admin").with(user(ALICE, "CUSTOMER")))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));
    }

    @Test
    void owner_canReadOwnResource() throws Exception {
        mvc.perform(get("/api/things/" + ALICE).with(user(ALICE))).andExpect(status().isOk());
    }

    @Test
    void someoneElsesResource_is404() throws Exception {
        mvc.perform(get("/api/things/" + ALICE).with(user(BOB)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void privilegedRole_canReadAnyonesResource() throws Exception {
        mvc.perform(get("/api/things/" + ALICE).with(user(BOB, "ADMIN"))).andExpect(status().isOk());
    }

    /** A Keycloak-shaped token, converted with the real authorities converter. */
    static JwtRequestPostProcessor user(UUID id, String... realmRoles) {
        return jwt()
            .jwt(j -> j.subject(id.toString()).claim("realm_access", Map.of("roles", List.of(realmRoles))))
            .authorities(new KeycloakRealmRoleConverter());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApp {

        @RestController
        static class Endpoints {
            @GetMapping("/api/catalog/movies") String catalog() { return "ok"; }
            @PostMapping("/api/catalog/movies") String createMovie() { return "ok"; }
            @GetMapping("/ws/info") String wsInfo() { return "ok"; }
            @PostMapping("/ws/info") String wsPost() { return "ok"; }
            @GetMapping("/actuator/health/liveness") String health() { return "UP"; }
            @GetMapping("/api/me") String me() { return CurrentUser.id().toString(); }
            @GetMapping("/api/ping") String ping() { return "pong"; }

            @GetMapping("/api/admin")
            @PreAuthorize("hasRole('ADMIN')")
            String admin() { return "ok"; }

            @GetMapping("/api/things/{owner}")
            String thing(@PathVariable UUID owner) {
                CurrentUser.requireOwnerOr(owner, "Thing", "ADMIN");
                return "ok";
            }
        }
    }
}
