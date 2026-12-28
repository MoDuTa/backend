package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.bike.domain.BikeSnapshots.Center;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.page.CursorCodec;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-05 정비센터 목록 조회 */
@Service
@RequiredArgsConstructor
public class ListCenters {
    private final JdbcClient jdbc;
    private final BikeSnapshots snapshots;
    private final DeploymentNames deployment;
    private final CursorCodec cursors;

    public record Position(String name, String id) {}

    private String region() {
        return deployment.tenantId().orElseThrow().value();
    }

    private static void require(boolean ok) {
        if (!ok) throw new BusinessException(BIK_INVALID_REQUEST);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<Center> execute(@Nullable String status, @Nullable String cursor, int size) {
        require(size >= 1
                && size <= 100
                && (status == null || Set.of("ENABLED", "DISABLED").contains(status)));
        Object[] conditions = {"API-BIK-10", region(), status, size};
        var after = cursors.decode(cursor, Position.class, conditions);
        var ids = jdbc.sql("""
 select center_id from maintenance_center where (?='' or use_status=?) and (center_name,center_id)>(?,?) order by center_name,center_id limit ?
 """)
                .params(
                        Objects.toString(status, ""),
                        Objects.toString(status, ""),
                        after == null ? "" : after.name(),
                        after == null ? "" : after.id(),
                        size + 1)
                .query(String.class)
                .list();
        var result = snapshots.details(ids.stream().limit(size).toList());
        return PageResponse.of(
                result,
                ids.size() > size
                        ? cursors.encode(
                                new Position(
                                        result.getLast().centerName(),
                                        result.getLast().centerId()),
                                conditions)
                        : null,
                size);
    }
}
