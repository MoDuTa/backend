package com.moduta.integration.api.me;

import static com.moduta.integration.domain.ProgressError.*;

import com.moduta.common.core.response.PageResponse;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.integration.application.ReadMigrationProgress;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class MigrationProgressController {
    private final ReadMigrationProgress progress;

    @GetMapping("/me/integration/migrations")
    public ResponseEntity<PageResponse<ReadMigrationProgress.Item>> read(
            CurrentUser user,
            @RequestHeader("X-Tenant-ID") String tenant,
            @RequestParam MultiValueMap<String, String> query) {
        if (user.role() != UserRole.CITIZEN || (user.sessionType() != null && !"NORMAL".equals(user.sessionType())))
            throw ITG_FORBIDDEN.failure();
        if (!Set.of("size", "cursor").containsAll(query.keySet())
                || query.values().stream().anyMatch(v -> v.size() != 1)) throw ITG_INVALID_INPUT.failure();
        String size = java.util.Objects.requireNonNullElse(query.getFirst("size"), "20");
        if (!size.matches("[1-9][0-9]?|100")) throw ITG_INVALID_INPUT.failure();
        try {
            return ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(progress.execute(user.userId(), tenant, query.getFirst("cursor"), Integer.parseInt(size)));
        } catch (org.springframework.dao.DataAccessException
                | org.springframework.transaction.TransactionException ex) {
            throw ITG_UNAVAILABLE.failure();
        }
    }
}
