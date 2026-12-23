package com.moduta.station.application.area;

import static com.moduta.station.domain.StationErrorCode.STN_AREA_UNAVAILABLE;
import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.station.application.area.dto.ListAdminAreasResult;
import com.moduta.station.application.area.mapper.AdminAreaResultMapper;
import com.moduta.station.domain.area.AdminArea;
import com.moduta.station.domain.area.AdminAreaRepository;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-STN-11 사본 대조용 조회. API-STN-18 기준표의 비교값과 응답 행을 같은 시점에서 읽는다. */
@Service
@RequiredArgsConstructor
public class ListAdminAreas {
    private static final int SIZE = 5000;
    private final AdminAreaRepository areas;
    private final AdminAreaResultMapper mapper;
    private final CursorCodec cursors;
    private final DeploymentNames deployment;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageSlice<ListAdminAreasResult, String> execute(@Nullable String cursor) {
        if ("".equals(cursor)) throw new BusinessException(STN_INVALID_INPUT);
        String region = deployment.tenantId().orElseThrow().value();
        String digest = areas.contentDigest().orElseThrow(() -> new BusinessException(STN_AREA_UNAVAILABLE));
        Object[] conditions = {"API-STN-18", region, SIZE, digest};
        String after = cursors.decode(cursor, String.class, conditions);
        if (after != null
                && (!after.matches("[0-9]{15}") || !Objects.equals(cursor, cursors.encode(after, conditions)))) {
            throw new BusinessException(STN_INVALID_INPUT);
        }
        var page = PageSlice.of(areas.list(after, SIZE + 1), SIZE, AdminArea::key);
        if (page.items().isEmpty()) throw new BusinessException(STN_INVALID_INPUT);
        return new PageSlice<>(
                page.items().stream().map(mapper::toResult).toList(), cursors.encode(page.nextKey(), conditions), SIZE);
    }
}
