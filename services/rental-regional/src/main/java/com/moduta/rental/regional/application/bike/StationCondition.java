package com.moduta.rental.regional.application.bike;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.regional.domain.RentalErrorCode;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 관리자 조회의 조건으로 받은 대여소 번호. 다른 지자체의 대여소로는 거르지 못한다(R-RNT-13). */
@Component
@RequiredArgsConstructor
public class StationCondition {

    private static final Pattern STATION_ID = Pattern.compile("[0-9]{3}-[!-~]{1,36}");

    private final DeploymentNames names;

    /** @param stationId 조건으로 보내지 않았으면 null */
    public void check(@Nullable String stationId) {
        if (stationId == null) {
            return;
        }
        if (!STATION_ID.matcher(stationId).matches()) {
            throw new BusinessException(RentalErrorCode.RNT_INVALID_REQUEST);
        }
        if (!stationId.startsWith(names.tenantId().orElseThrow().value())) {
            throw new BusinessException(RentalErrorCode.RNT_ACCESS_DENIED);
        }
    }
}
