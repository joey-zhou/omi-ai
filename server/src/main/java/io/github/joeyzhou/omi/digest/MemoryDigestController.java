package io.github.joeyzhou.omi.digest;

import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for generating and reviewing daily/weekly cross-session memory digests.
 */
@RestController
@RequestMapping("/v1/digests")
public class MemoryDigestController {

    private final MemoryDigestService digestService;

    public MemoryDigestController(MemoryDigestService digestService) {
        this.digestService = digestService;
    }

    @GetMapping
    public List<MemoryDigestRepository.DigestRecord> listDigests(
            @RequestParam(name = "space_id", required = false) Long spaceId,
            @RequestParam(defaultValue = "10") int limit) {
        AuthUser user = AuthContext.requireUser();
        return digestService.listRecent(user.userId(), spaceId, limit);
    }

    @PostMapping("/generate")
    public MemoryDigestRepository.DigestRecord generateDigest(@RequestBody(required = false) GenerateDigestRequest request) {
        AuthUser user = AuthContext.requireUser();
        String period = request == null || request.period() == null ? "weekly" : request.period();
        Long spaceId = request == null ? null : request.spaceId();
        boolean pushWebhook = request != null && Boolean.TRUE.equals(request.pushWebhook());
        return digestService.generate(user.userId(), spaceId, period, pushWebhook);
    }

    public record GenerateDigestRequest(String period, Long spaceId, Boolean pushWebhook) {
    }
}
