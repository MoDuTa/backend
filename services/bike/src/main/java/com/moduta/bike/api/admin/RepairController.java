package com.moduta.bike.api.admin;

import com.moduta.bike.application.*;
import com.moduta.common.core.response.*;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** F-BIK-04 자전거 정비 처리. */
@RestController
@RequestMapping("/admin/bike/repair-tasks")
@RequiredArgsConstructor
public class RepairController {
    private final BikeAccess access;
    private final RepairTasks tasks;
    private final SubmitRepair submit;

    @GetMapping
    public PageResponse<RepairTasks.Task> list(
            CurrentUser user,
            @RequestParam String centerId,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "20") int size) {
        access.local(user);
        return tasks.execute(centerId, cursor, size);
    }

    @GetMapping("/{intakeId}")
    public ApiResponse<RepairTasks.Status> detail(CurrentUser user, @PathVariable String intakeId) {
        access.local(user);
        return ApiResponse.of(tasks.execute(intakeId));
    }

    @PostMapping("/{intakeId}/submissions")
    public ResponseEntity<?> submit(
            CurrentUser user, @PathVariable String intakeId, @RequestBody SubmitRepair.Request body) {
        access.local(user);
        var data = submit.execute(intakeId, user.userId(), body);
        return ResponseEntity.status(data.has("resolvedAt") ? 200 : 202).body(ApiResponse.of(data));
    }
}
