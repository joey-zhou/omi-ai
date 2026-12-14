package io.github.joeyzhou.omi.security;

/**
 * Authenticated local user identity extracted from a validated JWT.
 */
public record AuthUser(long userId, String username, String displayName) {
}
