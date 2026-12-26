package com.moduta.station.domain.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.error.BusinessException;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** F-STN-02·03 관리자 대여소 등록과 정보·운영 상태 변경. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Station {
    @Id
    private String stationId;

    @Embedded
    private StationInfo info;

    private String status;
    private long stationVersion;

    private Station(String id, StationInfo info) {
        this.stationId = id;
        this.info = info;
        this.status = "WAIT_INSTALL";
        this.stationVersion = 1;
    }

    public static Station register(String id, StationInfo info) {
        return new Station(id, info);
    }

    public void changeBeacons(boolean installed) {
        if (installed && "WAIT_INSTALL".equals(status)) status = "OPERATING";
        stationVersion++;
    }

    public void checkVersion(long expected) {
        if (stationVersion != expected) throw new BusinessException(STN_VERSION_CONFLICT);
    }

    public void correct(StationInfo next) {
        if (!"OPERATING".equals(status) && !"PAUSED".equals(status))
            throw new BusinessException(STN_CHANGE_NOT_ALLOWED);
        if (!info.equals(next)) {
            info = next;
            stationVersion++;
        }
    }

    public void transition(String next, boolean otherReturnStation, boolean emergency) {
        if (status.equals(next)) {
            if (emergency) throw new BusinessException(STN_EMERGENCY_NOT_ALLOWED);
            return;
        }
        boolean allowed = switch (status) {
            case "WAIT_INSTALL" -> next.equals("CLOSED");
            case "OPERATING" -> next.equals("PAUSED") || next.equals("CLOSED");
            case "PAUSED" -> next.equals("OPERATING") || next.equals("CLOSED");
            default -> false;
        };
        if (!allowed) throw new BusinessException(STN_CHANGE_NOT_ALLOWED);
        if (emergency) {
            if (!status.equals("OPERATING") || !next.equals("PAUSED") || otherReturnStation)
                throw new BusinessException(STN_EMERGENCY_NOT_ALLOWED);
        } else if (!status.equals("WAIT_INSTALL") && !next.equals("OPERATING") && !otherReturnStation) {
            throw new BusinessException(STN_LAST_RETURN_STATION);
        }
        status = next;
        stationVersion++;
    }
}
