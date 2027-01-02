package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.rent.FailReason;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rental.Rental;
import com.moduta.rental.regional.domain.rental.RentalEnd;
import com.moduta.rental.regional.domain.rental.RideEnd;
import com.moduta.rental.regional.domain.rental.StartedRental;
import java.time.OffsetDateTime;

/** 대여 요청의 결과를 알리는 이벤트. 업무 변경과 같은 트랜잭션에서 부른다. */
public interface RentEventPort {

    /** 대여가 확정되지 않은 요청의 자리를 비우는 까닭(EV-RNT-11 {@code releaseReason}) */
    enum ReleaseReason {
        REQUEST_FAILED,
        REPORT_RELEASED
    }

    /**
     * EV-RNT-01 대여 확정.
     *
     * @param userId 대여의 이용자
     */
    void publishConfirmed(StartedRental rental, String userId);

    /**
     * EV-RNT-03 대여 종료.
     *
     * @param isCorrection 도난 전환을 단말의 반납 증거로 반납으로 바꿔 다시 보내는지(D-RNT-102)
     */
    void publishRideEnded(Rental rental, String userId, RideEnd end, boolean isCorrection, OffsetDateTime now);

    /** EV-RNT-08 이용권 사용 표시 해제 */
    void publishPassMarkReleased(RentRequest request, FailReason reason, OffsetDateTime now);

    /**
     * EV-RNT-11 이용자 선점 자리 해제.
     *
     * @param slotSeq 보내기 전에 올려 저장한 자리 차수
     */
    void publishSlotReleased(
            String userId, String rentRequestId, ReleaseReason reason, int slotSeq, OffsetDateTime now);

    /**
     * EV-RNT-11 끝난 대여의 자리 해제. 다시 보낼 때도 처음과 같은 요금과 자리 차수를 담는다(D-RNT-132).
     *
     * @param slotSeq 대여를 확정할 때의 자리 차수
     */
    void publishRentalEnded(String userId, RentalEnd end, int slotSeq, OffsetDateTime now);
}
