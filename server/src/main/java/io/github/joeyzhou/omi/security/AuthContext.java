package io.github.joeyzhou.omi.security;

/**
 * Thread-scoped holder for the authenticated user on the current HTTP request.
 */
public final class AuthContext {

    private static final ThreadLocal<AuthUser> CURRENT = new ThreadLocal<>();

    private AuthContext() {
    }

    public static void set(AuthUser user) {
        CURRENT.set(user);
    }

    public static AuthUser get() {
        return CURRENT.get();
    }

    public static AuthUser requireUser() {
        AuthUser user = CURRENT.get();
        if (user == null) {
            throw new UnauthorizedException("Authentication required");
        }
        return user;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
