package com.moduta.station.api.internal;

import static com.moduta.common.core.service.ServiceModule.FIELD_OPS;
import static com.moduta.station.domain.StationErrorCode.STN_AREA_UNAVAILABLE;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageResponse;
import com.moduta.common.web.auth.AllowedCallers;
import com.moduta.station.api.internal.dto.ListAdminAreasResponse;
import com.moduta.station.api.internal.mapper.InternalAdminAreaApiMapper;
import com.moduta.station.application.area.ListAdminAreas;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** F-STN-11 사본 대조용 조회. API-STN-18 관할 행정구역 기준표 조회. */
@RestController
@RequiredArgsConstructor
public class InternalAdminAreaController {
    private final ListAdminAreas listAdminAreas;
    private final InternalAdminAreaApiMapper mapper;

    @AllowedCallers(FIELD_OPS)
    @GetMapping("/internal/station/admin-areas")
    public PageResponse<ListAdminAreasResponse> listAdminAreas(
            @RequestParam(required = false) @Nullable String cursor) {
        try {
            var page = listAdminAreas.execute(cursor);
            return PageResponse.of(page.items().stream().map(mapper::toResponse).toList(), page.nextKey(), page.size());
        } catch (DataAccessException | TransactionException e) {
            // DB 연결을 얻지 못한 경우에도 Field Ops가 부분 목록으로 권역을 저장하지 않게 한다.
            throw new BusinessException(STN_AREA_UNAVAILABLE);
        }
    }
}
