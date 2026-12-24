package com.cinetix.gateway.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;

/** A stand-in controller on the routed paths; checks only the gateway's authentication rules. */
@WebFluxTest(controllers = SecurityConfigTest.Backend.class)
@Import({SecurityConfig.class, SecurityConfigTest.Backend.class})
class SecurityConfigTest {

    @Autowired WebTestClient client;
    @MockBean ReactiveJwtDecoder jwtDecoder;

    @Test
    void catalogReads_arePublic() {
        for (String path : new String[] {"/api/v1/movies", "/api/v1/movies/1", "/api/v1/cinemas/1/screens",
                                         "/api/v1/showtimes/1/seats", "/api/v1/promotions"}) {
            client.get().uri(path).exchange().expectStatus().isOk();
        }
    }

    @Test
    void catalogWrites_needAToken() {
        client.post().uri("/api/v1/movies").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void customerData_needsAToken() {
        client.get().uri("/api/v1/bookings/my").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/v1/users/me").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/v1/promotions/vouchers").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void validToken_isForwarded() {
        client.mutateWith(mockJwt()).get().uri("/api/v1/bookings/my").exchange().expectStatus().isOk();
    }

    @Test
    void webSocketHandshake_isPublic() {
        client.get().uri("/ws/showtime/ws/info").exchange().expectStatus().isOk();
    }

    @Test
    void corsPreflight_isNotBlocked() {
        client.method(HttpMethod.OPTIONS).uri("/api/v1/bookings").exchange().expectStatus().isOk();
    }

    @Test
    void pspWebhook_isPublic_becauseItIsSignedInstead() {
        client.post().uri("/api/v1/payments/webhook").exchange().expectStatus().isOk();
    }

    @Test
    void otherPaymentCalls_needAToken() {
        client.post().uri("/api/v1/payments/1/mock-checkout").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/v1/payments/webhook").exchange().expectStatus().isUnauthorized();
    }

    @RestController
    static class Backend {
        @GetMapping({"/api/v1/movies", "/api/v1/movies/1", "/api/v1/cinemas/1/screens", "/api/v1/showtimes/1/seats",
                     "/api/v1/promotions", "/api/v1/promotions/vouchers", "/api/v1/bookings/my", "/api/v1/users/me",
                     "/ws/showtime/ws/info"})
        String ok() { return "ok"; }

        @PostMapping({"/api/v1/movies", "/api/v1/payments/webhook", "/api/v1/payments/1/mock-checkout"})
        String create() { return "ok"; }

        @GetMapping("/api/v1/payments/webhook")
        String webhookGet() { return "ok"; }

        @RequestMapping(path = "/api/v1/bookings", method = RequestMethod.OPTIONS)
        String preflight() { return "ok"; }
    }
}
