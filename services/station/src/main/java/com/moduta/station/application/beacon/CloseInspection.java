package com.moduta.station.application.beacon;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.beacon.BeaconReadRepository.Result;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** API-STN-10 점검 결과 기록과 종료. 접수·교체와 동일한 지점 행을 잠근다. */
@Service
@RequiredArgsConstructor
public class CloseInspection {
    private final StationRepository stations;
    private final JdbcClient jdbc;

    @Transactional
    public Result execute(String inspectionId, @Nullable String resolution, @Nullable String memo, String actor) {
        if (!StationIds.isRequestKey(inspectionId)
                || !("NO_ISSUE".equals(resolution) || "OTHER".equals(resolution))
                || memo == null
                || memo.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c)))
            throw new BusinessException(STN_INVALID_INPUT);
        String site = jdbc.sql("select station_id from beacon_inspection where inspection_id=:id")
                .param("id", inspectionId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new BusinessException(STN_INSPECTION_NOT_FOUND));
        if (stations.lock(site).isEmpty()) throw new BusinessException(STN_INSPECTION_NOT_FOUND);
        return jdbc.sql("""
 update beacon_inspection set status='CLOSED',resolution=:resolution,memo=:memo,closed_by=:actor,
 closed_at=greatest(received_at,clock_timestamp()) where station_id=:site and inspection_id=:id and status='OPEN'
 returning inspection_id,status,resolution,closed_at
 """)
                .param("id", inspectionId)
                .param("site", site)
                .param("resolution", resolution)
                .param("memo", memo.strip())
                .param("actor", actor)
                .query(Result.class)
                .optional()
                .orElseThrow(() -> new BusinessException(STN_INSPECTION_CLOSED));
    }
}
