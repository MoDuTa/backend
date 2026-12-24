package com.moduta.rental.regional.application.copy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.domain.copy.CopySyncRequestRepository;
import com.moduta.rental.regional.domain.copy.CopyTarget;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-RNT-26 사본 갱신·대조(5단계). 판정을 막은 사본 한 건만 원본에 물어 맞춘다. 같은 대상은 10분(안)에 한 번만 묻는다.
 *
 * <p>막힌 판정의 응답을 보낸 뒤에 따로 부른다. 판정은 이 결과를 기다리지 않고, 다음 시도부터 맞춘 사본을 쓴다(D-RNT-106).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncBlockedCopy {

    private static final Duration ASK_INTERVAL = Duration.ofMinutes(10);

    private final CopySyncRequestRepository requests;
    private final BikePort bikePort;
    private final StationPort stationPort;
    private final ApplyBikeChange applyBikeChange;
    private final ApplyStationChange applyStationChange;
    private final RestorePolicyCopy restorePolicyCopy;
    private final DatabaseTime databaseTime;

    /** 원본이 응답하지 않으면 지금 사본을 그대로 둔다. 하루 한 번 대조가 맞춘다. */
    public void execute(SyncBlockedCopyCommand command) {
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        CopyTarget target = switch (command.kind()) {
            case BIKE -> CopyTarget.BIKE;
            case STATION, BEACON -> CopyTarget.STATION;
            case POLICY -> CopyTarget.POLICY;
        };
        if (requests.requestIfElapsed(target, command.id(), now, ASK_INTERVAL) == 0) {
            return;
        }
        try {
            switch (command.kind()) {
                case BIKE ->
                    bikePort.getSnapshots(List.of(command.id())).snapshots().forEach(applyBikeChange::execute);
                case STATION ->
                    stationPort
                            .getSnapshots(List.of(command.id()))
                            .snapshots()
                            .forEach(station -> applyStationChange.execute(station, true));
                case BEACON ->
                    stationPort
                            .findByBeacon(command.id())
                            .forEach(station -> applyStationChange.execute(station, true));
                case POLICY -> restorePolicyCopy.execute();
            }
        } catch (RuntimeException e) {
            log.warn("막힌 판정의 사본을 원본에서 받지 못했습니다: {}", command, e);
        }
    }
}
