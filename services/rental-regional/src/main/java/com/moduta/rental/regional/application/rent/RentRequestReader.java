package com.moduta.rental.regional.application.rent;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult;
import com.moduta.rental.regional.application.rent.dto.ReadRentRequestResult.Badge;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rental.RentalPeriod;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 대여 요청의 상태와 표시를 만든다(F-RNT-02 2단계). 결과 확인과 단말 증거 전달이 같은 값을 준다. */
@Component
@RequiredArgsConstructor
public class RentRequestReader {

    /** 허가값을 준 뒤 이만큼 지나면 결과 확인 중으로 보여 준다. */
    private static final Duration CHECKING_AFTER = Duration.ofSeconds(15);

    /** 잠금 해제 실패를 신고할 수 있는 시간(R-RNT-11) */
    private static final Duration REPORTABLE = Duration.ofHours(24);

    private final RentRequestRepository requests;
    private final RentalRepository rentals;
    private final DatabaseTime databaseTime;

    /** 본인의 대여 요청이 아니면 비어 있다. */
    public Optional<ReadRentRequestResult> find(String userId, String rentRequestId) {
        return requests.find(rentRequestId)
                .filter(request -> request.isOwnedBy(userId))
                .map(this::read);
    }

    private ReadRentRequestResult read(RentRequest request) {
        String id = request.rentRequestId();
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        boolean isConfirmed = request.status() == RentRequestStatus.CONFIRMED;
        RentalPeriod rental = isConfirmed ? rentals.findPeriod(id).orElseThrow() : null;
        return new ReadRentRequestResult(
                id, request.status(), badgeOf(request, now), rental, request.failReason(), canReport(request, now));
    }

    private static @Nullable Badge badgeOf(RentRequest request, OffsetDateTime now) {
        if (!request.isPending()) {
            return null;
        }
        if (request.escalatedAt() != null) {
            return Badge.ADMIN_CHECKING;
        }
        OffsetDateTime lastPermitAt = request.lastPermitAt();
        return lastPermitAt != null && now.isAfter(lastPermitAt.plus(CHECKING_AFTER)) ? Badge.CHECKING : null;
    }

    /** 대여로 확정됐으면 이용 중일 때, 아니면 마지막 허가값에서 하루 안에 신고할 수 있다. 처리 전인 신고가 있으면 다시 받지 않는다. */
    private boolean canReport(RentRequest request, OffsetDateTime now) {
        OffsetDateTime lastPermitAt = request.lastPermitAt();
        boolean isReportable = request.status() == RentRequestStatus.CONFIRMED
                ? rentals.isOpen(request.rentRequestId())
                : lastPermitAt != null && now.isBefore(lastPermitAt.plus(REPORTABLE));
        return isReportable && !requests.hasOpenUnlockReport(request.rentRequestId());
    }
}
