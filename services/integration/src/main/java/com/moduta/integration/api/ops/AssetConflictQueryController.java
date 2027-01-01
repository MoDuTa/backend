package com.moduta.integration.api.ops;

import static com.moduta.integration.domain.ConflictReadError.*;
import static com.moduta.integration.domain.ProgressError.ITG_INVALID_INPUT;

import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.integration.application.ReadAssetConflicts;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class AssetConflictQueryController {
    private final ReadAssetConflicts conflicts;

    @GetMapping("/ops/integration/ended/asset-conflicts")
    public ResponseEntity<PageResponse<ReadAssetConflicts.Item>> read(
            CurrentUser user,
            @RequestHeader("X-Tenant-ID") String tenant,
            @RequestParam MultiValueMap<String, String> query) {
        if (user.role() != UserRole.ROOT || (user.sessionType() != null && !"NORMAL".equals(user.sessionType())))
            throw ITG_FORBIDDEN.failure();
        if (!Set.of("size", "cursor").containsAll(query.keySet())
                || query.values().stream().anyMatch(v -> v.size() != 1)) throw ITG_INVALID_INPUT.failure();
        String size = java.util.Objects.requireNonNullElse(query.getFirst("size"), "20");
        if (!size.matches("[1-9][0-9]?|100")) throw ITG_INVALID_INPUT.failure();
        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(conflicts.execute(user.userId(), tenant, query.getFirst("cursor"), Integer.parseInt(size)));
        } catch (org.springframework.dao.DataAccessException
                | org.springframework.transaction.TransactionException ex) {
            throw ITG_UNAVAILABLE.failure();
        }
    }
}
