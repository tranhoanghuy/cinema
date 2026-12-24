package com.cinetix.gateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

/**
 * Edge authentication: anonymous callers may browse the catalog and open the SockJS endpoints, and the PSP
 * may post its webhook (payment-service checks the HMAC signature); every other request needs a valid Keycloak JWT. Role and ownership checks stay in each service.
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    private static final String[] PUBLIC_CATALOG_READS = {
        "/api/v1/movies", "/api/v1/movies/**",
        "/api/v1/cinemas", "/api/v1/cinemas/**",
        "/api/v1/showtimes", "/api/v1/showtimes/**",
        "/api/v1/promotions"
    };

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
            .csrf(ServerHttpSecurity.CsrfSpec::disable)
            .authorizeExchange(auth -> auth
                // CORS preflights carry no token; the gateway's CORS filter answers them.
                .pathMatchers(HttpMethod.OPTIONS).permitAll()
                .pathMatchers("/actuator/health/**").permitAll()
                .pathMatchers(HttpMethod.GET, PUBLIC_CATALOG_READS).permitAll()
                .pathMatchers("/ws/**").permitAll()
                .pathMatchers(HttpMethod.POST, "/api/v1/payments/webhook").permitAll()
                .anyExchange().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
            .build();
    }
}
