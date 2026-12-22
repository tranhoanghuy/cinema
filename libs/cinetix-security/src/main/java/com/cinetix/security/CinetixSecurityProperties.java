package com.cinetix.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * @param publicPaths endpoints reachable without a token, each {@code "[METHOD ]/ant/pattern"},
 *                    e.g. {@code "GET /api/v1/movies/**"} or {@code "/ws/**"} (any method).
 *                    Everything else requires a valid JWT.
 */
@ConfigurationProperties("cinetix.security")
public record CinetixSecurityProperties(@DefaultValue List<String> publicPaths) {}
