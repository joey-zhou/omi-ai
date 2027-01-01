package io.github.joeyzhou.omi.selfhosted;

import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exports a portable self-hosted connection profile (Custom STT WS URL, Developer Webhooks,
 * auth header templates, paired device nicknames, and copy-ready snippets).
 */
@RestController
@RequestMapping("/api/self-hosted")
public class SelfHostedProfileController {

    private final SelfHostedProfileService profileService;

    public SelfHostedProfileController(SelfHostedProfileService profileService) {
        this.profileService = profileService;
    }

    @GetMapping("/profile")
    public ResponseEntity<SelfHostedProfileService.SelfHostedProfile> exportProfile(
            HttpServletRequest request,
            @RequestParam(name = "language", defaultValue = "zh") String language,
            @RequestParam(name = "download", defaultValue = "false") boolean download) {
        AuthUser user = AuthContext.requireUser();
        String proto = firstNonBlank(request.getHeader("X-Forwarded-Proto"), request.getScheme());
        String host = firstNonBlank(request.getHeader("X-Forwarded-Host"), request.getHeader(HttpHeaders.HOST));
        SelfHostedProfileService.SelfHostedProfile profile =
                profileService.exportProfile(user, proto, host, language);

        ResponseEntity.BodyBuilder builder = ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON);
        if (download) {
            builder.header(
                    HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename("omi-self-hosted-profile.json").build().toString());
        }
        return builder.body(profile);
    }

    private static String firstNonBlank(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary : fallback;
    }
}
