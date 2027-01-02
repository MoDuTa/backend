package com.moduta.station.application.stock;

import com.moduta.station.domain.station.StationStockRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-STN-06 등록 커밋 직후 해당 지점의 보류 건을 복구한다. 기존 일일 대조 시 중단된 복구도 이어 간다. */
@Service
@RequiredArgsConstructor
public class RecoverStock {

    private final StationStockRepository repository;
    private final ReceiveStock receive;

    @TransactionalEventListener
    void afterRegistration(com.moduta.station.application.beacon.RecoverInspections.Registered event) {
        execute(event.stationId());
    }

    public void execute(@Nullable String site) {
        var pending = repository.pending(site);
        pending.forEach(receive::execute);
    }
}
