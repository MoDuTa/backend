package com.moduta.station.api.internal;

import static com.moduta.common.core.service.ServiceModule.INTEGRATION;
import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.station.application.station.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

/** F-STN-05·10 대여소와 비콘 일괄 등록. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/internal/station/import-jobs/{jobId}")
public class StationImportController {
    private final ReceiveStationImport receive;
    private final ReadStationImport read;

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
    public ReadStationImport.Response results(
            @PathVariable String jobId, @RequestParam MultiValueMap<String, String> query) {

        if (!Set.of("stage", "cursor").containsAll(query.keySet())
                || query.values().stream().anyMatch(v -> v.size() != 1)
                || !query.containsKey("stage")) throw new BusinessException(STN_INVALID_INPUT);

        return checked(() -> read.execute(
                jobId, java.util.Objects.requireNonNull(query.getFirst("stage")), query.getFirst("cursor")));
    }

    private static <T> T checked(java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (DataAccessException | CannotCreateTransactionException e) {
            throw new BusinessException(STN_IMPORT_UNAVAILABLE);
        }
    }
}
