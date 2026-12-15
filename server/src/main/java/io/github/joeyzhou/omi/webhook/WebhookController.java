package io.github.joeyzhou.omi.webhook;

import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for configuring and testing WeCom / Feishu / DingTalk / Slack action-item webhooks.
 */
@RestController
@RequestMapping("/v1/webhooks")
public class WebhookController {

    private final WebhookDeliveryService webhookDeliveryService;

    public WebhookController(WebhookDeliveryService webhookDeliveryService) {
        this.webhookDeliveryService = webhookDeliveryService;
    }

    @GetMapping
    public List<WebhookDto> list(@RequestParam(name = "space_id", required = false) Long spaceId) {
        AuthUser user = AuthContext.requireUser();
        return webhookDeliveryService.list(user.userId(), spaceId).stream()
                .map(WebhookDto::from)
                .toList();
    }

    @PostMapping
    public WebhookDto create(@Valid @RequestBody CreateWebhookRequest request) {
        AuthUser user = AuthContext.requireUser();
        WebhookRepository.WebhookRecord saved = webhookDeliveryService.create(
                user.userId(),
                request.spaceId(),
                request.name(),
                request.platform(),
                request.endpointUrl(),
                request.secret());
        return WebhookDto.from(saved);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        webhookDeliveryService.delete(user.userId(), id);
    }

    @PostMapping("/{id}/test")
    public WebhookDeliveryService.DeliveryResult test(@PathVariable long id) {
        AuthUser user = AuthContext.requireUser();
        return webhookDeliveryService.sendTest(user.userId(), id);
    }

    public record CreateWebhookRequest(
            Long spaceId,
            @NotBlank String name,
            @NotBlank String platform,
            @NotBlank String endpointUrl,
            String secret) {
    }

    public record WebhookDto(
            long id,
            Long spaceId,
            String name,
            String platform,
            String endpointUrl,
            boolean hasSecret,
            boolean enabled) {

        static WebhookDto from(WebhookRepository.WebhookRecord r) {
            return new WebhookDto(
                    r.id(),
                    r.spaceId(),
                    r.name(),
                    r.platform(),
                    r.endpointUrl(),
                    r.secret() != null && !r.secret().isBlank(),
                    r.enabled());
        }
    }
}
