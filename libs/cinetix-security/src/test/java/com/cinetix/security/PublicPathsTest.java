package com.cinetix.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicPathsTest {

    @Test
    void parsesMethodAndPattern() {
        var matcher = PublicPaths.parse("GET /api/v1/movies/**");

        assertThat(matcher.matches(request("GET", "/api/v1/movies/42"))).isTrue();
        assertThat(matcher.matches(request("POST", "/api/v1/movies/42"))).isFalse();
        assertThat(matcher.matches(request("GET", "/api/v1/bookings/1"))).isFalse();
    }

    @Test
    void patternWithoutMethod_matchesAnyMethod() {
        var matcher = PublicPaths.parse("  /ws/**  ");

        assertThat(matcher.matches(request("POST", "/ws/abc"))).isTrue();
    }

    @Test
    void rejectsMalformedEntries() {
        assertThatThrownBy(() -> PublicPaths.parse("FETCH /x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PublicPaths.parse("GET")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PublicPaths.parse("")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void realmRolesBecomeSpringRoles() {
        var authorities = new KeycloakRealmRoleConverter().convert(jwt(Map.of("realm_access",
            Map.of("roles", List.of("ADMIN", "offline_access")))));

        assertThat(authorities).extracting(Object::toString)
            .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_offline_access");
    }

    @Test
    void tokenWithoutRealmRoles_hasNoAuthorities() {
        assertThat(new KeycloakRealmRoleConverter().convert(jwt(Map.of("roles", List.of("ADMIN"))))).isEmpty();
        assertThat(new KeycloakRealmRoleConverter().convert(jwt(Map.of("realm_access", "garbage")))).isEmpty();
    }

    private static MockHttpServletRequest request(String method, String uri) {
        var request = new MockHttpServletRequest(method, uri);
        request.setServletPath(uri);
        return request;
    }

    private static Jwt jwt(Map<String, Object> claims) {
        var builder = Jwt.withTokenValue("t").header("alg", "none").subject("u")
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        claims.forEach(builder::claim);
        return builder.build();
    }
}
