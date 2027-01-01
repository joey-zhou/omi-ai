package io.github.joeyzhou.omi.device;

import io.github.joeyzhou.omi.security.AuthContext;
import io.github.joeyzhou.omi.security.AuthUser;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST endpoints for listing paired Omi devices and updating local custom nicknames, languages, and tags.
 */
@RestController
@RequestMapping("/v1/devices")
public class DeviceController {

    private final DeviceService deviceService;

    public DeviceController(DeviceService deviceService) {
        this.deviceService = deviceService;
    }

    @GetMapping
    public List<DeviceService.DeviceProfile> listDevices() {
        AuthUser user = AuthContext.requireUser();
        return deviceService.listDevices(user.userId());
    }

    @PutMapping("/{deviceUid}")
    public DeviceService.DeviceProfile upsertDevice(
            @PathVariable String deviceUid,
            @RequestBody DeviceService.DeviceUpdateRequest request) {
        AuthUser user = AuthContext.requireUser();
        return deviceService.upsertMetadata(user.userId(), deviceUid, request);
    }

    @DeleteMapping("/{deviceUid}")
    public void deleteDevice(@PathVariable String deviceUid) {
        AuthUser user = AuthContext.requireUser();
        deviceService.deleteMetadata(user.userId(), deviceUid);
    }
}
