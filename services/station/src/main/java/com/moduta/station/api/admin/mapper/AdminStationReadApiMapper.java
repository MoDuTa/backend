package com.moduta.station.api.admin.mapper;

import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.core.response.PageResponse;
import com.moduta.station.api.admin.dto.GetAdminStationResponse;
import com.moduta.station.api.admin.dto.ListAdminStationsResponse;
import com.moduta.station.api.admin.dto.StationInventoryResponse;
import com.moduta.station.application.station.dto.GetAdminStationResult;
import com.moduta.station.application.station.dto.ListAdminStationsCommand;
import com.moduta.station.application.station.dto.ListAdminStationsResult;
import com.moduta.station.application.station.dto.StationInventoryResult;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. API-STN-04·05의 검색 조건과 응답. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface AdminStationReadApiMapper {
    // 검색 조건을 모두 생략한 첫 쪽도 비어 있는 명령으로 전달한다.
    default ListAdminStationsCommand toCommand(
            @Nullable String status, @Nullable String cursor, @Nullable Integer size) {
        return ListAdminStationsCommand.builder()
                .status(status)
                .cursor(cursor)
                .size(size)
                .build();
    }

    default PageResponse<ListAdminStationsResponse> toResponse(ListAdminStationsResult result) {
        return PageResponse.of(
                result.getItems().stream().map(this::toItem).toList(), result.getNextCursor(), result.getSize());
    }

    default ApiResponse<GetAdminStationResponse> toResponse(GetAdminStationResult result) {
        return ApiResponse.of(toDetail(result));
    }

    ListAdminStationsResponse toItem(ListAdminStationsResult.Item item);

    GetAdminStationResponse toDetail(GetAdminStationResult result);

    StationInventoryResponse toInventory(StationInventoryResult result);
}
