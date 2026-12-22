package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.station.application.station.dto.ChangeStationCommand;
import com.moduta.station.application.station.dto.GetAdminStationResult;
import com.moduta.station.domain.copy.TenantSnapshot.Change;
import com.moduta.station.domain.station.Station;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationInfo;
import com.moduta.station.domain.station.StationRepository;
import com.moduta.station.domain.station.StationWriteRepository;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. API-STN-06. */
@Service
@RequiredArgsConstructor
public class ChangeStation {
    private final StationRepository stations;
    private final StationWriteRepository writes;
    private final StationChangeLog history;
    private final StationTenantGuard guard;
    private final GetAdminStation detail;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;

    public GetAdminStationResult execute(String id, ChangeStationCommand change, String actor, UserRole role) {
        if (!StationIds.isLocal(id, names.tenantId().orElseThrow().value()))
            throw new BusinessException(STN_STATION_NOT_FOUND);
        validate(change);
        Change emergency;
        if (Boolean.TRUE.equals(change.getEmergencyPause())) {
            if (role != UserRole.TENANT_MASTER) throw new BusinessException(STN_FORBIDDEN);
            emergency = guard.emergency();
        } else {
            guard.restoreMissingStatus();
            emergency = null;
        }
        return Objects.requireNonNull(transaction.execute(tx -> save(id, change, actor, emergency)));
    }

    private GetAdminStationResult save(String id, ChangeStationCommand c, String actor, @Nullable Change emergency) {
        // 같은 지역에서 두 관리자가 각각 다른 마지막 지점을 닫는 경우도 한 건씩 판정한다.
        guard.lockForChange(emergency);
        Station station = stations.lock(id).orElseThrow(() -> new BusinessException(STN_STATION_NOT_FOUND));
        long version = Objects.requireNonNull(c.getExpectedStationVersion());
        station.checkVersion(version);
        var before = StationChangeLog.State.of(station);
        String status = c.getStatus();
        if (status != null) {
            station.transition(status, writes.otherReturnStation(id), emergency != null);
        } else {
            StationInfo info = merge(c, station.getInfo());
            station.correct(info);
            if (c.getDistrictCode() != null) writes.checkArea(info);
        }
        if (version != station.getStationVersion()) {
            stations.flush();
            history.update(
                    station,
                    before,
                    actor,
                    Objects.requireNonNull(c.getReason()),
                    Boolean.TRUE.equals(c.getConfirmedSameSite()),
                    emergency == null ? null : emergency.current().appliedNo());
        }
        return detail.execute(id);
    }

    private static void validate(ChangeStationCommand c) {
        Long version = c.getExpectedStationVersion();
        String reason = c.getReason();
        String status = c.getStatus();
        boolean location = c.getAddress() != null || c.getLatitude() != null || c.getLongitude() != null;
        boolean codes = c.getDistrictCode() != null || c.getAdminDongCode() != null;
        boolean info = location
                || codes
                || c.getStationName() != null
                || c.getRackCount() != null
                || c.isHoursProvided()
                || c.isDaysProvided();
        if (version == null
                || version < 1
                || version > 9007199254740991L
                || reason == null
                || reason.isBlank()
                || (status != null) == info
                || (status != null && !Set.of("OPERATING", "PAUSED", "CLOSED").contains(status))
                || (location ? !Boolean.TRUE.equals(c.getConfirmedSameSite()) : c.getConfirmedSameSite() != null)
                || (c.getEmergencyPause() != null && (!c.getEmergencyPause() || !"PAUSED".equals(status)))) {
            throw new BusinessException(STN_INVALID_INPUT);
        }
        if ((location || codes) && (c.getDistrictCode() == null || c.getAdminDongCode() == null)) {
            throw new BusinessException(STN_INVALID_AREA);
        }
    }

    private static StationInfo merge(ChangeStationCommand c, StationInfo previous) {
        return new StationInfo(
                Objects.requireNonNullElse(c.getStationName(), previous.stationName()),
                Objects.requireNonNullElse(c.getAddress(), previous.address()),
                Objects.requireNonNullElse(c.getLatitude(), previous.latitude()),
                Objects.requireNonNullElse(c.getLongitude(), previous.longitude()),
                Objects.requireNonNullElse(c.getDistrictCode(), previous.districtCode()),
                Objects.requireNonNullElse(c.getAdminDongCode(), previous.adminDongCode()),
                Objects.requireNonNullElse(c.getRackCount(), previous.rackCount()),
                c.isHoursProvided() ? c.getOperatingHours() : previous.operatingHours(),
                c.isDaysProvided() ? c.getClosedDays() : previous.closedDays());
    }
}
