package com.moduta.simulator.application.port;

import com.moduta.simulator.domain.copy.StationSnapshot;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 지역 station의 사본 대조용 조회(API-STN-15·16). */
public interface StationPort {

    /** 대여소의 번호와 버전 한 쪽. {@code cursor}가 null이면 첫 쪽이다. */
    VersionPage listVersions(String tenantId, @Nullable String cursor);

    /** 대여소의 지금 값. 한 번에 {@link VersionPage#SNAPSHOT_COUNT}곳까지. 원본에 없는 대여소는 빠진다. */
    List<StationSnapshot> getSnapshots(String tenantId, List<String> stationIds);
}
