package com.moduta.bike.api.internal;

import static com.moduta.bike.domain.BikeError.*;
import static com.moduta.common.core.service.ServiceModule.INTEGRATION;

import com.moduta.bike.application.*;
import com.moduta.bike.domain.BikeNumber;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/bike/import-jobs/{jobId}")
public class BikeImportController {
    private final ReceiveBikeImport receive;
    private final ReadBikeImport read;

    @AllowedCallers(INTEGRATION)
    @PostMapping("/batches")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<?> batch(
            @PathVariable String jobId, @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body) {
        return checked(() -> ApiResponse.of(receive.execute(jobId, key, body, false)));
    }

    @AllowedCallers(INTEGRATION)
    @PostMapping("/resumptions")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<?> resume(
            @PathVariable String jobId, @RequestHeader("Idempotency-Key") String key, @RequestBody JsonNode body) {
        return checked(() -> ApiResponse.of(receive.execute(jobId, key, body, true)));
    }

    @AllowedCallers(INTEGRATION)
    @GetMapping("/results")
    public ReadBikeImport.Response results(
            @PathVariable String jobId, @RequestParam MultiValueMap<String, String> query) {
        BikeNumber.requireRequestKey(jobId);
        if (!Set.of("stage", "cursor").containsAll(query.keySet())
                || query.values().stream().anyMatch(v -> v.size() != 1)
                || !query.containsKey("stage")) throw new BusinessException(BIK_INVALID_REQUEST);
        if (!"BIKE".equals(query.getFirst("stage"))) throw new BusinessException(BIK_IMPORT_CONFLICT);
        return checked(() -> read.execute(jobId, query.getFirst("cursor")));
    }

    private static <T> T checked(java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (DataAccessException | CannotCreateTransactionException e) {
            throw new BusinessException(BIK_IMPORT_UNAVAILABLE);
        }
    }
}
