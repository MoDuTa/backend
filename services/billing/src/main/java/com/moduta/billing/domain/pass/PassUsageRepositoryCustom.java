package com.moduta.billing.domain.pass;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface PassUsageRepositoryCustom {

    /** 같은 대여 요청 번호가 이미 있으면 0. 먼저 온 기록은 바뀌지 않는다. */
    int insertIfAbsent(PassUsage usage);

    /** 사용 표시 없이 해제나 확정이 먼저 온 요청의 해제 기록을 만든다. 이미 있으면 0. 늦게 온 사용 표시는 이 기록 때문에 거절된다 */
    int insertReleasedIfAbsent(String rentRequestId, String passId, PassOwner owner, OffsetDateTime closedAt);

    /** 이미 해제됐거나 대여가 확정·무효로 끝났으면 0 */
    int releaseIfMarked(String rentRequestId, OffsetDateTime closedAt);

    /** 유효 사용으로 확정한다. 이미 확정·무효로 끝났으면 0 */
    int useIfNotRecorded(String rentRequestId, String rentalId, OffsetDateTime rideStartedAt, OffsetDateTime closedAt);

    /**
     * 환불 중이거나 환불된 이용권의 대여. 상태는 그대로 두고 어느 대여인지만 남긴다. 이미 확정·무효로 끝났으면 0
     *
     * @param isConfirmHeld 환불이 거절되면 유효 사용으로 되살릴지
     */
    int keepRideIfNotRecorded(
            String rentRequestId, String rentalId, OffsetDateTime rideStartedAt, boolean isConfirmHeld);

    /** 이용권이 환불 중일 때 보관한 대여를 모두 유효 사용으로 확정한다. 그사이 무효가 된 대여는 보관이 지워져 있어 바꾸지 않는다. */
    int useHeldRides(String passId, OffsetDateTime closedAt);

    /** 이용권이 환불 중일 때 보관한 대여의 보관 표시를 지운다. 사용으로 확정하지는 않는다. */
    List<HeldRide> discardHeldRides(String passId);

    /** 요금 없이 끝난 대여로 사용에서 뺀다. 확정된 사용도 뺀다. 이미 뺐으면 0 */
    int invalidateIfValid(String rentRequestId, String rentalId, OffsetDateTime rideStartedAt, OffsetDateTime closedAt);

    /**
     * 이미 남긴 대여를 대여 번호로 찾아 사용에서 뺀다.
     *
     * @return 유효 대여를 다시 셀 이용권. 이미 뺐으면 비어 있다
     */
    Optional<String> invalidateRideIfValid(String rentalId, OffsetDateTime closedAt);

    /** 이 시각보다 먼저 표시했는데 해제도 대여 확정도 오지 않은 사용 표시를 지자체별로 센다. */
    Map<String, Integer> countStaleByTenant(OffsetDateTime markedBefore);

    /** 이용권이 환불 중일 때 확정돼 보관한 대여 */
    record HeldRide(String rentRequestId, String rentalId, OffsetDateTime startedAt) {}
}
