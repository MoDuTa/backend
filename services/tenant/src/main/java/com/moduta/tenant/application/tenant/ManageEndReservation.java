package com.moduta.tenant.application.tenant;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-06 운영 종료 예정 관리 */
@Service
@RequiredArgsConstructor
public class ManageEndReservation {
    private final StatusReservations reservations;

    @Transactional
    public StatusReservations.Result execute(StatusReservations.Command command) {
        return reservations.change(command, "ENDED");
    }
}
