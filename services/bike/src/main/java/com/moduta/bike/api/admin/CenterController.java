package com.moduta.bike.api.admin;

import com.moduta.bike.application.MaintenanceCenters;
import com.moduta.bike.domain.BikeSnapshots.Center;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/admin/bike/maintenance-centers")
@RequiredArgsConstructor
public class CenterController {
    private final BikeAccess access;
    private final MaintenanceCenters centers;

    @GetMapping
    public PageResponse<Center> list(
            CurrentUser user,
            @RequestParam(required = false) @Nullable String useStatus,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        access.local(user);
        return centers.list(useStatus, cursor, size);
    }

    @PostMapping
    public ResponseEntity<?> create(CurrentUser user, IdempotencyKey key, @RequestBody JsonNode body) {
        access.local(user);
        var response = centers.register(key, body);
        return ResponseEntity.status(response.status()).body(response.body());
    }

    @PatchMapping("/{centerId}")
    public ApiResponse<Center> update(CurrentUser user, @PathVariable String centerId, @RequestBody JsonNode body) {
        access.local(user);
        return ApiResponse.of(centers.update(centerId, user.userId(), body));
    }
}
