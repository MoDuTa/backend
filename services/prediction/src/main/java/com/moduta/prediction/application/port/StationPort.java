package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.copy.StationSnapshot;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 같은 지역 station의 사본 대조용 조회(API-STN-15·16). */
public interface StationPort {

    /** 폐쇄한 곳까지 모든 대여소의 번호와 버전 한 쪽. {@code cursor}가 null이면 첫 쪽이다. */
    VersionPage listVersions(@Nullable String cursor);

    /**
     * 대여소의 지금 값. 값이 계약과 다르거나 원본에 없는 대여소는 빠진다.
     *
     * @param stationIds 500곳 이하
     */
    List<StationSnapshot> getSnapshots(List<String> stationIds);
}
