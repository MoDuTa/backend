package com.moduta.mileage.application.query;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_STATION_LIST_INVALID;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.domain.target.TargetRepository;
import com.moduta.mileage.domain.target.TargetRepository.StationTargetView;
import com.moduta.mileage.domain.target.TargetType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-04 대여소별 마일리지 대상 조회 (API-MIL-07, 비로그인 공개 조회). */
@Service
@RequiredArgsConstructor
public class QueryStationTargets {

    private static final int MAX_STATIONS = 200;
    private static final int MAX_STATION_ID_LENGTH = 40;

    private final TargetRepository targetRepository;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true)
    public List<StationTargetItem> execute(@Nullable String rawTenantId, @Nullable List<String> rawStationIds) {
        String tenantId = QueryValidationSupport.requireTenantId(rawTenantId);
        if (rawStationIds == null || rawStationIds.isEmpty()) {
            throw new BusinessException(MIL_STATION_LIST_INVALID);
        }

        Set<String> deduped = new LinkedHashSet<>();
        for (String stationId : rawStationIds) {
            if (stationId == null
                    || stationId.isBlank()
                    || stationId.length() > MAX_STATION_ID_LENGTH
                    || !stationId.startsWith(tenantId)) {
                throw new BusinessException(MIL_STATION_LIST_INVALID);
            }
            deduped.add(stationId);
            if (deduped.size() > MAX_STATIONS) {
                throw new BusinessException(MIL_STATION_LIST_INVALID);
            }
        }

        List<String> orderedIds = new ArrayList<>(deduped);
        Instant now = databaseTime.now();
        Map<String, StationTargetView> validTargets =
                targetRepository.findCurrentValidTargets(tenantId, orderedIds, now);

        List<StationTargetItem> results = new ArrayList<>(orderedIds.size());
        for (String stationId : orderedIds) {
            StationTargetView view = validTargets.get(stationId);
            if (view == null) {
                results.add(new StationTargetItem(stationId, TargetType.NONE, 0, 0, null, null, null));
            } else {
                results.add(new StationTargetItem(
                        stationId,
                        view.targetType(),
                        view.expectedRent(),
                        view.expectedReturn(),
                        view.validFrom(),
                        view.validTo(),
                        view.decidedAt()));
            }
        }
        return results;
    }

    public record StationTargetItem(
            String stationId,
            TargetType targetType,
            int expectedRent,
            int expectedReturn,
            @Nullable Instant validFrom,
            @Nullable Instant validTo,
            @Nullable Instant decidedAt) {}
}
