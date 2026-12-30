package com.moduta.rental.regional.application.device;

import com.moduta.rental.regional.domain.rent.RentRequestRepository;
import com.moduta.rental.regional.domain.rental.RentalRepository;
import com.moduta.rental.regional.domain.templock.TempUnlockRequestRepository;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 한 메시지가 다루는 대여 요청과 대여를 한꺼번에 잠근다.
 *
 * <p>자전거를 잠근 뒤 다른 대여를 기다리면 그 대여를 잠그고 자전거를 기다리는 쪽과 서로 막히므로, 판정을 시작하기 전에 번호 순으로 모두 잠근다. 단말의 행을 잠근 뒤에 부른다.
 */
@Component
@RequiredArgsConstructor
class EvidenceLocks {

    private final RentRequestRepository rentRequests;
    private final RentalRepository rentals;
    private final TempUnlockRequestRepository tempUnlocks;

    /** @param requestIds 대여 번호, 대여 요청 번호, 임시잠금 해제 요청 번호. 없는 번호가 섞여 있어도 된다 */
    void lock(Set<String> requestIds) {
        Set<String> rentalIds = new HashSet<>(requestIds);
        rentalIds.addAll(tempUnlocks.findRentalIds(requestIds));
        rentRequests.lockAll(rentalIds);
        rentals.lockAll(rentalIds);
    }
}
