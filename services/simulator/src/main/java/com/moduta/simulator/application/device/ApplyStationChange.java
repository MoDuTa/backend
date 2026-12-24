package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.copy.CopySyncRepository;
import com.moduta.simulator.domain.copy.StationCopyRepository;
import com.moduta.simulator.domain.copy.StationSnapshot;
import com.moduta.simulator.domain.copy.SyncSchedule;
import com.moduta.simulator.domain.copy.VirtualBeaconRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-11 자산 사본 반영(3~4단계). 대여소 사본을 바꾸고 가상 비콘을 설치된 목록과 같게 맞춘다. */
@Service
@RequiredArgsConstructor
public class ApplyStationChange {

    private final StationCopyRepository stations;
    private final VirtualBeaconRepository beacons;
    private final CopySyncRepository syncs;
    private final SyncSchedule schedule;
    private final Clock clock;

    /** 이미 반영한 버전이거나 더 낮으면 아무것도 바꾸지 않는다(E2). */
    @Transactional
    public void execute(StationSnapshot station) {
        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        syncs.createIfAbsent(station.tenantId(), schedule.nextAfter(now, station.tenantId()));
        if (stations.upsertIfNewer(station) == 1) {
            beacons.replaceInstalled(station, now);
        }
    }
}
