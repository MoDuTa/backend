package com.moduta.simulator.application.port;

import com.moduta.simulator.domain.copy.BikeSnapshot;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 지역 bike의 사본 대조용 조회(API-BIK-16·17). */
public interface BikePort {

    /** 자전거의 번호와 버전 한 쪽. {@code cursor}가 null이면 첫 쪽이다. */
    VersionPage listVersions(String tenantId, @Nullable String cursor);

    /** 자전거의 지금 값. 한 번에 {@link VersionPage#SNAPSHOT_COUNT}대까지. 원본에 없는 자전거는 빠진다. */
    List<BikeSnapshot> getSnapshots(String tenantId, List<String> bikeNos);
}
