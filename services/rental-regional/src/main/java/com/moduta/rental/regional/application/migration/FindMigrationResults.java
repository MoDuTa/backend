package com.moduta.rental.regional.application.migration;

import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.application.migration.dto.MigrationResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.migration.MigratedRental;
import com.moduta.rental.regional.domain.migration.MigratedRentalRepository;
import com.moduta.rental.regional.domain.migration.MigrationOutcome;
import com.moduta.rental.regional.domain.migration.MigrationRequest;
import com.moduta.rental.regional.domain.migration.MigrationRequestRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-35 이관된 과거 대여 저장(저장 결과 조회). 아무것도 저장하지 않는다. */
@Service
@RequiredArgsConstructor
public class FindMigrationResults {

    private static final int MAX_ITEMS = 100;

    private final MigrationRequestRepository requests;
    private final MigratedRentalRepository rentals;

    /** 물은 순서대로 답한다. */
    @Transactional(readOnly = true)
    public List<MigrationResult> execute(List<String> reflectRequestIds) {
        if (reflectRequestIds.size() > MAX_ITEMS) {
            throw new BusinessException(RentalErrorCode.RNT_TOO_MANY_ITEMS);
        }
        Map<String, MigrationRequest> found = requests.findAll(reflectRequestIds).stream()
                .collect(Collectors.toMap(MigrationRequest::reflectRequestId, Function.identity()));
        List<String> historyIds = found.values().stream()
                .map(MigrationRequest::historyId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<String, MigratedRental> saved = rentals.findAll(historyIds).stream()
                .collect(Collectors.toMap(MigratedRental::getHistoryId, Function.identity()));
        Map<String, String> firstIds = requests.findFirstRequestIds(historyIds);
        return reflectRequestIds.stream()
                .map(id -> toResult(id, found.get(id), saved, firstIds))
                .toList();
    }

    private static MigrationResult toResult(
            String reflectRequestId,
            @Nullable MigrationRequest request,
            Map<String, MigratedRental> saved,
            Map<String, String> firstIds) {
        if (request == null) {
            return new MigrationResult(reflectRequestId, MigrationOutcome.NONE, null, null, null);
        }
        @Nullable String historyId = request.historyId();
        return new MigrationResult(
                reflectRequestId,
                request.outcome(),
                request.rejectReason(),
                request.outcome() == MigrationOutcome.LINKED ? firstIds.get(historyId) : null,
                historyId == null ? null : saved.get(historyId));
    }
}
