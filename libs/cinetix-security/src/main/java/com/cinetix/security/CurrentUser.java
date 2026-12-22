package com.cinetix.security;

import com.cinetix.common.exception.ResourceNotFoundException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Arrays;
import java.util.UUID;

/** The caller of the current request, as identified by its Keycloak JWT. */
public final class CurrentUser {

    private CurrentUser() {}

    public static UUID id() {
        return UUID.fromString(jwt().getSubject());
    }

    public static String email() {
        return jwt().getClaimAsString("email");
    }

    public static boolean hasAnyRole(String... roles) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null) return false;
        return auth.getAuthorities().stream()
            .anyMatch(a -> Arrays.stream(roles).anyMatch(r -> a.getAuthority().equals("ROLE_" + r)));
    }

    /**
     * Passes if the caller owns the resource or holds one of {@code roles}. Otherwise the resource is
     * reported as not found, so other users' ids cannot be probed for existence.
     */
    public static void requireOwnerOr(UUID ownerId, String resource, String... roles) {
        if (!id().equals(ownerId) && !hasAnyRole(roles)) {
            throw new ResourceNotFoundException(resource);
        }
    }

    private static Jwt jwt() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof Jwt jwt) return jwt;
        throw new AuthenticationCredentialsNotFoundException("No authenticated user");
    }
}
