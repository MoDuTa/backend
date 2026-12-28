package com.moduta.fieldops.api.admin.mapper;

import com.moduta.fieldops.api.admin.dto.AdminRequest;
import com.moduta.fieldops.api.admin.dto.AdminResponse;
import com.moduta.fieldops.application.admin.dto.AdminResult;
import com.moduta.fieldops.domain.area.AreaTable.Selection;
import java.util.List;
import org.mapstruct.Mapper;

/** F-FOP-01·02 관리자 API와 업무 입출력 변환. */
@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface AdminApiMapper {
    Selection toSelection(AdminRequest.Region input);

    List<Selection> toSelections(List<AdminRequest.Region> inputs);

    AdminResponse.Summary toResponse(AdminResult.Summary value);

    AdminResponse.Region toResponse(com.moduta.fieldops.domain.area.AreaTable.Region value);

    AdminResponse.Station toResponse(AdminResult.Station value);

    AdminResponse.Member toResponse(AdminResult.Member value);

    AdminResponse.Detail toResponse(AdminResult.Detail value);

    AdminResponse.Area toResponse(AdminResult.Area value);

    default List<String> copyIds(List<String> ids) {
        return List.copyOf(ids);
    }

    AdminResponse.Saved toResponse(AdminResult.Saved value);

    AdminResponse.Driver toResponse(AdminResult.Driver value);

    AdminResponse.Assigned toResponse(AdminResult.Assigned value);

    AdminResponse.DepartureTimes toResponse(AdminResult.DepartureTimes value);
}
