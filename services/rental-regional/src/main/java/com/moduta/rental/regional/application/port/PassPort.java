package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.rent.PassEligibility;
import com.moduta.rental.regional.domain.rent.PassRejection;
import com.moduta.rental.regional.domain.rent.RentRequest;
import java.util.Optional;

/** billing이 가진 이용권. 응답이 없으면 {@code RemoteCallException}을 던진다. */
public interface PassPort {

    /** API-BIL-20 */
    PassEligibility getEligibility(String userId);

    /**
     * API-BIL-21 이용권 사용 표시. 표시했으면 비어 있다.
     *
     * @param userId 대여 요청의 이용자
     */
    Optional<PassRejection> mark(RentRequest request, String userId);

    /** API-BIL-22 이 요청의 사용 표시가 지금도 남아 있는지. billing에 기록이 없으면 비어 있다. */
    Optional<Boolean> findMarked(String rentRequestId);
}
