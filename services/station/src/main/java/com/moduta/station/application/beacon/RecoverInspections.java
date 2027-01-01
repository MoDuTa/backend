package com.moduta.station.application.beacon;

import com.moduta.station.domain.beacon.BeaconWriteRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-STN-08 등록 커밋 직후 해당 지점의 보류 건을 복구한다. 기존 일일 대조 시 중단된 복구도 이어 간다. */
@Service
@RequiredArgsConstructor
public class RecoverInspections {
    public record Registered(String stationId) {}

    private final BeaconWriteRepository beacons;
    private final ReceiveInspection receive;

    @TransactionalEventListener
    void afterRegistration(Registered event) {
        execute(event.stationId());
    }

    public void execute(@Nullable String site) {
        var pending = beacons.pending(site);
        pending.forEach(receive::execute);
    }
}
