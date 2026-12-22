package com.cinetix.identity.adapter.rest;

import com.cinetix.identity.infrastructure.persistence.UserProfileJpaRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserProfileControllerSecurityTest {

    private final UserProfileJpaRepository repo = mock(UserProfileJpaRepository.class);

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getById_isAdminOnly() {
        when(repo.findById(any())).thenReturn(Optional.empty());
        new ApplicationContextRunner()
            .withUserConfiguration(MethodSecurity.class)
            .withBean(UserProfileController.class, () -> new UserProfileController(repo))
            .run(ctx -> {
                UserProfileController controller = ctx.getBean(UserProfileController.class);
                UUID someone = UUID.randomUUID();

                signIn("CUSTOMER");
                assertThatThrownBy(() -> controller.getById(someone)).isInstanceOf(AccessDeniedException.class);
                verify(repo, never()).findById(any());

                signIn("ADMIN");
                assertThat(controller.getById(someone).getStatusCode().value()).isEqualTo(404);
            });
    }

    @Configuration
    @EnableMethodSecurity
    static class MethodSecurity {}

    private static void signIn(String... roles) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject(UUID.randomUUID().toString()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
            Arrays.stream(roles).map(r -> new SimpleGrantedAuthority("ROLE_" + r)).toList()));
    }
}
