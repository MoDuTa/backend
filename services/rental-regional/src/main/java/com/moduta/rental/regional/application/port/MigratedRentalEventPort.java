package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.migration.MigratedRental;

/** EV-RNT-12 이관 대여 저장 */
public interface MigratedRentalEventPort {

    /**
     * 새로 저장한 이관 대여를 알린다.
     *
     * @param userId 대여한 회원. 저장할 때는 늘 있다
     */
    void publishSaved(MigratedRental rental, String userId);
}
