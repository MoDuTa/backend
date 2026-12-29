package com.moduta.billing.application.charge.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-07 대여별 청구 상태 조회. 본인이나 소속 지자체 가운데 한 범위로만 찾는다. */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class FindRentalChargesQuery {
    private final List<String> rentalIds;

    /** 본인 조회의 회원 번호 */
    private final @Nullable String userId;

    /** 지자체 관리자 조회의 소속 지자체 */
    private final @Nullable String tenantId;

    public static FindRentalChargesQuery ofUser(String userId, List<String> rentalIds) {
        return new FindRentalChargesQuery(rentalIds, userId, null);
    }

    public static FindRentalChargesQuery ofTenant(String tenantId, List<String> rentalIds) {
        return new FindRentalChargesQuery(rentalIds, null, tenantId);
    }
}
