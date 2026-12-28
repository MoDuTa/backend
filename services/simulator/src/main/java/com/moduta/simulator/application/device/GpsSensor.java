package com.moduta.simulator.application.device;

import com.moduta.simulator.domain.anomaly.AnomalyType;
import com.moduta.simulator.domain.device.GpsPoint;
import com.moduta.simulator.domain.device.VirtualDevice;
import com.moduta.simulator.domain.device.VirtualLocation;
import com.moduta.simulator.domain.device.VirtualLocationRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 가상 위치에서 재는 GPS(R-SIM-03). 창고이거나 GPS 없음 재현이면 빈 목록이고, GPS 어긋남 재현이면 옮긴 좌표다(R-SIM-06). */
@Component
@RequiredArgsConstructor
class GpsSensor {

    private static final BigDecimal ERROR_M = new BigDecimal("8.0");
    /** 위도 약 150m */
    private static final BigDecimal OFFSET_DEGREES = new BigDecimal("0.00135");

    /** 잠금 결과에 싣는 최근 위치의 수(D-SIM-15) */
    private static final int LOCK_POINTS = 5;
    /** 잠근 뒤에도 더 재는 시간 */
    private static final int SECONDS_AFTER_LOCK = 3;
    /** 상태 보고 주기 동안 1분마다 잰 수 */
    private static final int REPORT_POINTS = 10;

    private final VirtualLocationRepository locations;

    /** 멈춘 때부터 잠근 뒤 3초까지 1초마다 잰 것 가운데 마지막 5개까지. 멈추자마자 잠그면 4개다. */
    List<GpsPoint> measureForLock(LockedCandidate device, VirtualLocation location, OffsetDateTime lockedAt) {
        OffsetDateTime stoppedAt = location.getStoppedAt();
        if (stoppedAt == null) {
            return List.of();
        }
        // DB를 바꿔 이어받으면 시각이 조금 뒤로 가서 멈춘 시각이 잠근 시각보다 늦을 수 있다
        OffsetDateTime from = stoppedAt.isBefore(lockedAt) ? stoppedAt : lockedAt;
        long last = Duration.between(from, lockedAt).toSeconds() + SECONDS_AFTER_LOCK;
        List<OffsetDateTime> times = LongStream.rangeClosed(Math.max(0, last - LOCK_POINTS + 1), last)
                .mapToObj(from::plusSeconds)
                .toList();
        return measure(device, times);
    }

    /** 지난 10분 동안 1분마다 잰 것. 그사이 위치가 바뀌었거나 부팅했으면 그 뒤의 것만이고, 지금 것은 늘 있다. */
    List<GpsPoint> measureForReport(LockedCandidate device, VirtualLocation location, OffsetDateTime now) {
        VirtualDevice virtualDevice = device.device();
        OffsetDateTime since = location.since();
        List<OffsetDateTime> times = new ArrayList<>();
        for (int minutesAgo = REPORT_POINTS - 1; minutesAgo > 0; minutesAgo--) {
            OffsetDateTime time = now.minusMinutes(minutesAgo);
            if (!time.isBefore(virtualDevice.getBootedAt()) && (since == null || !time.isBefore(since))) {
                times.add(time);
            }
        }
        times.add(now);
        return measure(device, times);
    }

    private List<GpsPoint> measure(LockedCandidate device, List<OffsetDateTime> times) {
        if (device.has(AnomalyType.GPS_NONE)) {
            return List.of();
        }
        List<GpsPoint> points = locations.measure(device.device().getDeviceId(), times, ERROR_M);
        return device.has(AnomalyType.GPS_OFFSET)
                ? points.stream().map(GpsSensor::offset).toList()
                : points;
    }

    /** 극지방을 넘지 않게 적도 쪽으로 옮긴다. */
    private static GpsPoint offset(GpsPoint point) {
        BigDecimal latitude = point.latitude().signum() < 0
                ? point.latitude().add(OFFSET_DEGREES)
                : point.latitude().subtract(OFFSET_DEGREES);
        return new GpsPoint(latitude, point.longitude(), point.horizontalErrorM(), point.measuredAt());
    }
}
