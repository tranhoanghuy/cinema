package com.cinetix.security;

import org.springframework.http.HttpMethod;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.List;
import java.util.Set;

final class PublicPaths {

    /** Probes and metrics; the gateway does not route /actuator, so these are cluster-internal. */
    static final List<String> ALWAYS = List.of("GET /actuator/health/**", "GET /actuator/prometheus");

    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");

    private PublicPaths() {}

    static RequestMatcher parse(String entry) {
        String[] parts = entry.trim().split("\\s+");
        if (parts.length == 1 && parts[0].startsWith("/")) {
            return AntPathRequestMatcher.antMatcher(parts[0]);
        }
        if (parts.length == 2 && METHODS.contains(parts[0]) && parts[1].startsWith("/")) {
            return AntPathRequestMatcher.antMatcher(HttpMethod.valueOf(parts[0]), parts[1]);
        }
        throw new IllegalArgumentException(
            "Invalid cinetix.security.public-paths entry '" + entry + "', expected '[METHOD ]/pattern'");
    }
}
