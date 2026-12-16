package io.github.joeyzhou.omi.settings;

import io.github.joeyzhou.omi.security.AuthContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for hot-configuring LLM and ASR providers from the Web workspace.
 */
@RestController
@RequestMapping("/v1/settings/runtime")
public class RuntimeSettingsController {

    private final RuntimeSettingsService settingsService;

    public RuntimeSettingsController(RuntimeSettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @GetMapping
    public RuntimeSettingsService.RuntimeSettingsView getSettings() {
        AuthContext.requireUser();
        return settingsService.getMaskedView();
    }

    @PutMapping
    public RuntimeSettingsService.RuntimeSettingsView updateSettings(
            @RequestBody RuntimeSettingsService.RuntimeSettingsUpdate request) {
        AuthContext.requireUser();
        return settingsService.update(request);
    }

    @PostMapping("/test")
    public RuntimeSettingsService.ProbeResult testConnection() {
        AuthContext.requireUser();
        return settingsService.testLlmConnection();
    }
}
