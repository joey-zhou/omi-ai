package io.github.joeyzhou.omi.security;

import io.github.joeyzhou.omi.config.OmiProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Self-contained HS256 JWT issuer and verifier replacing Firebase Auth.
 */
@Service
public class JwtTokenService {

    private static final Logger log = LoggerFactory.getLogger(JwtTokenService.class);
    private static final String HMAC_ALG = "HmacSHA256";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final byte[] signingKey;
    private final long expirationSeconds;
    private final ObjectMapper objectMapper;

    public JwtTokenService(OmiProperties properties, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.expirationSeconds = properties.getJwt().getExpirationSeconds();
        this.signingKey = deriveKey(properties.getJwt().getSecret());
    }

    public String issueToken(AuthUser user) {
        Instant now = Instant.now();
        Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", String.valueOf(user.userId()));
        payload.put("username", user.username());
        payload.put("name", user.displayName());
        payload.put("iat", now.getEpochSecond());
        payload.put("exp", now.plusSeconds(expirationSeconds).getEpochSecond());

        String encodedHeader = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(header));
        String encodedPayload = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));
        String signingInput = encodedHeader + "." + encodedPayload;
        String signature = URL_ENCODER.encodeToString(hmacSha256(signingInput));
        return signingInput + "." + signature;
    }

    public Optional<AuthUser> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            byte[] providedSig = URL_DECODER.decode(parts[2]);
            byte[] expectedSig = hmacSha256(parts[0] + "." + parts[1]);
            // Constant-time comparison prevents timing side channels on signature verification.
            if (!MessageDigest.isEqual(expectedSig, providedSig)) {
                return Optional.empty();
            }
            JsonNode claims = objectMapper.readTree(URL_DECODER.decode(parts[1]));
            long exp = claims.path("exp").asLong(0L);
            if (exp <= Instant.now().getEpochSecond()) {
                return Optional.empty();
            }
            long userId = Long.parseLong(claims.path("sub").asText());
            String username = claims.path("username").asText("");
            String displayName = claims.path("name").asText(username);
            if (username.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new AuthUser(userId, username, displayName));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }

    private byte[] deriveKey(String secret) {
        byte[] raw = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
        if (raw.length >= 32) {
            return raw;
        }
        log.warn("Configured JWT secret is shorter than 32 bytes; deriving a 256-bit key via SHA-256");
        try {
            return MessageDigest.getInstance("SHA-256").digest(raw);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private byte[] hmacSha256(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(signingKey, HMAC_ALG));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("JWT HMAC calculation failed", ex);
        }
    }
}
