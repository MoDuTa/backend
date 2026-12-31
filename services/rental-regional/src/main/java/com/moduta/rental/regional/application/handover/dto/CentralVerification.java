package com.moduta.rental.regional.application.handover.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 중앙이 확정한 인수 검증 한 차수의 결과 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CentralVerification {
    private final int verifyRound;
    private final boolean passed;
    private final int sourceCount;
    private final int receivedCount;
    private final int missingCount;
    private final int mismatchCount;
    /** 누락 번호. 앞서 확정한 결과를 다시 받은 것이면 없다 */
    private final @Nullable List<String> missingIds;

    private final @Nullable List<String> mismatchIds;
    /** 조회가 실패한 권한 */
    private final List<String> failedRoles;
}
