package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.bike.domain.BikeSnapshots.Center;
import com.moduta.common.core.error.BusinessException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-BIK-05 정비센터 수정 */
@Service
@RequiredArgsConstructor
public class UpdateCenter {
    private final JdbcClient jdbc;
    private final BikeSnapshots snapshots;
    private final MaintenanceCenters centers;

    @Transactional
    public Center execute(String id, String actor, JsonNode body) {
        if (body.has("centerId") && !id.equals(body.path("centerId").asString("")))
            throw new BusinessException(BIK_CENTER_CONFLICT);
        var version = body.path("expectedCenterVersion");
        MaintenanceCenters.require(version.isIntegralNumber() && version.canConvertToLong() && version.asLong() > 0);
        var current = jdbc.sql("select center_version from maintenance_center where center_id=? for update")
                .param(id)
                .query(Long.class)
                .optional()
                .orElseThrow(() -> new BusinessException(BIK_NOT_FOUND));
        if (current != version.asLong()) throw new BusinessException(BIK_CENTER_CONFLICT);
        var old = snapshots.details(List.of(id)).getFirst();
        var v = centers.parse(body, old);
        String reason = MaintenanceCenters.text(body, "changeReason", "");
        if (v.centerName().equals(old.centerName())
                && v.address().equals(old.address())
                && v.latitude().compareTo(old.latitude()) == 0
                && v.longitude().compareTo(old.longitude()) == 0
                && v.useStatus().equals(old.useStatus())) return old;
        jdbc.sql(
                        "update maintenance_center set center_name=?,address=?,latitude=?,longitude=?,use_status=?,center_version=center_version+1 where center_id=?")
                .params(v.centerName(), v.address(), v.latitude(), v.longitude(), v.useStatus(), id)
                .update();
        var center = centers.view(id, current + 1, v);
        centers.append(center, v, actor, reason, null);
        return center;
    }
}
