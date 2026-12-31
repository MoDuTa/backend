package com.moduta.integration.api.admin;

import static com.moduta.integration.domain.ProgressError.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.integration.application.ResolveAssetConflict;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class AssetConflictController {
    private final ResolveAssetConflict resolution;

    public record Evidence(String serviceRecordId) {}

    @PostMapping("/admin/integration/ended/asset-conflicts/{id}/resolution")
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void resolve(
            CurrentUser user,
            @RequestHeader("X-Tenant-ID") String tenant,
            @PathVariable String id,
            @RequestBody Evidence body) {
        if (user.role() != UserRole.ROOT || (user.sessionType() != null && !"NORMAL".equals(user.sessionType())))
            throw ITG_FORBIDDEN.failure();
        resolution.execute(user.userId(), tenant, id, body.serviceRecordId());
    }
}
