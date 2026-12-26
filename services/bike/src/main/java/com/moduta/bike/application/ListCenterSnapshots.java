package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.BikeSnapshots;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-BIK-08 API-BIK-19 정비센터 사본 일괄 조회. */
@Service
@RequiredArgsConstructor
public class ListCenterSnapshots {
    private final BikeSnapshots snapshots;

    public PageResponse<BikeSnapshots.Center> execute(List<String> ids) {
        if (ids.isEmpty()) throw new BusinessException(BIK_INVALID_REQUEST);
        ids.forEach(BikeNumber::requireRequestKey);
        return SnapshotPage.all(SnapshotPage.read(() -> snapshots.details(ids)));
    }
}
