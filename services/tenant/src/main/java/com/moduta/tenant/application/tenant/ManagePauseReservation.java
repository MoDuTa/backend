package com.moduta.tenant.application.tenant;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-05 운영 중지 예정 관리 */
@Service
@RequiredArgsConstructor
public class ManagePauseReservation {
    private final StatusReservations reservations;

    @Transactional
    public StatusReservations.Result execute(StatusReservations.Command command) {
        return reservations.change(command, "PAUSED");
    }
}
