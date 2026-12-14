package io.github.joeyzhou.omi.security;

import io.github.joeyzhou.omi.config.OmiProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Local username/password authentication and initial owner bootstrap service.
 */
@Service
public class AuthService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final JwtTokenService jwtTokenService;
    private final OmiProperties properties;

    public AuthService(
            UserRepository userRepository,
            PasswordHasher passwordHasher,
            JwtTokenService jwtTokenService,
            OmiProperties properties) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.jwtTokenService = jwtTokenService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        String username = properties.getAuth().getBootstrapUsername();
        String password = properties.getAuth().getBootstrapPassword();
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            return;
        }
        if (userRepository.findByUsername(username).isEmpty()) {
            String displayName = properties.getAuth().getBootstrapDisplayName();
            String resolvedName = (displayName == null || displayName.isBlank()) ? username : displayName;
            userRepository.create(username, passwordHasher.hash(password), resolvedName);
            log.info("Bootstrapped default local account '{}'", username);
        }
    }

    public LoginResult login(String username, String password) {
        UserRepository.UserRecord record = userRepository.findByUsername(username)
                .orElseThrow(() -> new UnauthorizedException("Invalid username or password"));
        if (!passwordHasher.matches(password, record.passwordHash())) {
            throw new UnauthorizedException("Invalid username or password");
        }
        AuthUser user = record.toAuthUser();
        return new LoginResult(jwtTokenService.issueToken(user), "Bearer", jwtTokenService.getExpirationSeconds(), user);
    }

    public LoginResult register(String username, String password, String displayName) {
        if (userRepository.findByUsername(username).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        String resolvedName = (displayName == null || displayName.isBlank()) ? username : displayName.trim();
        long userId = userRepository.create(username.trim(), passwordHasher.hash(password), resolvedName);
        AuthUser user = new AuthUser(userId, username.trim(), resolvedName);
        return new LoginResult(jwtTokenService.issueToken(user), "Bearer", jwtTokenService.getExpirationSeconds(), user);
    }

    public record LoginResult(String token, String tokenType, long expiresIn, AuthUser user) {
    }
}
