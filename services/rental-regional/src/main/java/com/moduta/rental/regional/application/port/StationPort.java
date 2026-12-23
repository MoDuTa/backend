package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.copy.StationSnapshot;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 같은 지역 station의 사본 대조용 조회(API-STN-15·16·17). */
public interface StationPort {

    /** 대여소의 번호와 버전 한 쪽. {@code cursor}가 null이면 첫 쪽이다. */
    VersionPage listVersions(@Nullable String cursor);

    /** 대여소의 지금 값. 원본에 없는 대여소는 빠진다. */
    List<StationSnapshot> getSnapshots(List<String> stationIds);

    /** 그 비콘이 지금 설치된 대여소. 없으면 비어 있다. */
    List<StationSnapshot> findByBeacon(String beaconId);
}
