package com.moduta.billing.domain.notice;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 아직 끝나지 않은 보유자 알림 작업.
 *
 * @param lastUserId 마지막으로 처리한 회원 번호. 시작하지 않았으면 null
 * @param createdAt 운영 중지·종료를 반영하며 작업을 저장한 시각. 알림의 업무 발생 시각이다(D-BIL-69)
 */
public record ClosureNoticeJob(
        String tenantId, long appliedNo, @Nullable String lastUserId, OffsetDateTime createdAt) {

    public ClosureNoticeJob advancedTo(String userId) {
        return new ClosureNoticeJob(tenantId, appliedNo, userId, createdAt);
    }
}
