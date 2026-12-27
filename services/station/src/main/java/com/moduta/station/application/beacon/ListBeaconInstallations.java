package com.moduta.station.application.beacon;

import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.station.domain.beacon.BeaconReadRepository;
import com.moduta.station.domain.beacon.BeaconReadRepository.*;
import com.moduta.station.domain.station.StationIds;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** API-STN-08 대여소별 비콘 설치와 열린 점검 목록. */
@Service
@RequiredArgsConstructor
public class ListBeaconInstallations {
    private final BeaconReadRepository reads;
    private final CursorCodec cursors;
    private final DeploymentNames names;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page execute(@Nullable String cursor, int size) {
        if (size < 1 || size > 100 || "".equals(cursor)) throw new BusinessException(STN_INVALID_INPUT);
        String region = names.tenantId().orElseThrow().value();
        Object[] scope = {"API-STN-08", region, size};
        String after = cursors.decode(cursor, String.class, scope);
        if (after != null && !StationIds.isLocal(after, region)) throw new BusinessException(STN_INVALID_INPUT);
        var page = PageSlice.of(reads.sites(after, size + 1), size, Site::stationId);
        return new Page(reads.load(page.items()), cursors.encode(page.nextKey(), scope), size);
    }
}
