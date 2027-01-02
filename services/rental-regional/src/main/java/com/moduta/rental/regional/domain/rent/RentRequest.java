package com.moduta.rental.regional.domain.rent;

import com.moduta.rental.regional.domain.device.DeviceKey;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * 대여 요청(ERD 3.2). 암호화한 세션 키는 담지 않는다.
 *
 * @param userId 탈퇴를 확정한 회원의 요청이면 null
 * @param deviceKey 첫 승인 때 서명을 확인한 단말 공개키
 * @param isSlotTaken 중앙 rental의 자리 잡기 결과. 답을 기록하기 전이면 null
 * @param isPassMarked billing의 이용권 사용 표시 결과. 답을 기록하기 전이면 null
 * @param lastPermitAt 마지막 허가값 발급 시각. 허가값을 준 적이 없으면 null
 * @param attemptDeadlineAt 시도 마감. 이관한 대여의 요청이면 null
 * @param isReleasedByReport 이용자 신고로 자리를 비웠는지
 * @param slotSeq 자리 차수(D-RNT-211)
 */
public record RentRequest(
        String rentRequestId,
        @Nullable String userId,
        String bikeNo,
        DeviceKey deviceKey,
        String stationId,
        String policyVersion,
        String passId,
        int rideMinutes,
        RentRequestStatus status,
        @Nullable Boolean isSlotTaken,
        @Nullable Boolean isPassMarked,
        OffsetDateTime approvedAt,
        @Nullable OffsetDateTime lastPermitAt,
        @Nullable OffsetDateTime attemptDeadlineAt,
        @Nullable OffsetDateTime escalatedAt,
        @Nullable FailReason failReason,
        @Nullable OffsetDateTime decidedAt,
        boolean isReleasedByReport,
        int slotSeq) {

    private static final Duration REPORTABLE = Duration.ofHours(24);

    public boolean isPending() {
        return status == RentRequestStatus.PENDING_UNLOCK;
    }

    /** 같은 요청으로 더 시도할 수 있는지. 결과가 정해졌거나 신고로 자리를 비웠거나 시도 마감이 지났으면 안 된다(R-RNT-03). */
    public boolean canRetry(OffsetDateTime receivedAt) {
        return isPending() && !isReleasedByReport && receivedAt.isBefore(deadline());
    }

    /** 시도 마감. 앱이 승인한 요청에는 반드시 있다. */
    public OffsetDateTime deadline() {
        return Objects.requireNonNull(attemptDeadlineAt);
    }

    /** 그때 잠금 해제 실패를 신고할 수 있는지. 대여로 확정되지 않은 요청은 마지막 허가값 발급 뒤 24시간까지다(D-RNT-78). */
    public boolean canReportAt(OffsetDateTime time) {
        return lastPermitAt != null && time.isBefore(lastPermitAt.plus(REPORTABLE));
    }

    public boolean isOwnedBy(String user) {
        return user.equals(userId);
    }
}
