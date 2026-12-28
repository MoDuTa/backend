package com.moduta.simulator.application.device;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.domain.copy.BikeCopyRepository;
import com.moduta.simulator.domain.copy.BikeSnapshot;
import com.moduta.simulator.domain.copy.CopySyncRepository;
import com.moduta.simulator.domain.copy.SyncSchedule;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-11 자산 사본 반영(1~2단계, A1). 자전거의 단말 공개키가 바뀌면 가상 단말의 식별번호 연결을 다시 맞춘다. */
@Service
@RequiredArgsConstructor
public class ApplyBikeChange {

    private final BikeCopyRepository bikes;
    private final VirtualDeviceRepository devices;
    private final CopySyncRepository syncs;
    private final SyncSchedule schedule;
    private final Clock clock;
    private final DatabaseTime databaseTime;

    /**
     * 이미 반영한 버전이거나 더 낮으면 아무것도 바꾸지 않는다(E2). 맞는 가상 단말이 없으면 사본만 남긴다(E1).
     *
     * <p>{@link SendEventsBeforeUnlink}를 먼저 부른다. 거기서 예약한 잠금을 하지 못했거나 그 뒤에 도착한 단말을 떼야 하면 {@link
     * ArrivedLockPendingException}으로 모두 되돌린다. 부르는 쪽은 처음부터 다시 한다(E3).
     */
    @Transactional
    public void execute(BikeSnapshot bike) {
        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        syncs.createIfAbsent(bike.tenantId(), schedule.nextAfter(now, bike.tenantId()));
        Set<String> changedPrints = bikes.applyIfNewer(bike);
        if (changedPrints.isEmpty()) {
            return;
        }
        // 연결할 자전거는 단말을 잠근 뒤에 사본에서 다시 읽는다. 먼저 읽으면 함께 온 다른 자전거의 변경을 놓친다(D-SIM-38)
        List<String> deviceIds = devices.lockByFingerprints(changedPrints);
        if (!deviceIds.isEmpty()) {
            List<String> notLocked = devices.findMovedWithArrivedLock(
                    deviceIds, databaseTime.now().atOffset(ZoneOffset.UTC));
            if (!notLocked.isEmpty()) {
                throw new ArrivedLockPendingException(notLocked);
            }
            devices.unlinkMoved(deviceIds);
            devices.linkWaiting(deviceIds, now);
        }
    }
}
