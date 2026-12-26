package com.moduta.bike.application;

import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.common.core.response.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-BIK-08 API-BIK-18 정비센터 버전 전체 조회. */
@Service
@RequiredArgsConstructor
public class ListCenterVersions {
    private final BikeSnapshots snapshots;

    public PageResponse<BikeSnapshots.CenterVersion> execute() {
        return SnapshotPage.all(SnapshotPage.read(snapshots::centers));
    }
}
