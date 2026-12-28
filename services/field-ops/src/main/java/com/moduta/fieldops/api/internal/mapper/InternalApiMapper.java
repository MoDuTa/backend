package com.moduta.fieldops.api.internal.mapper;

import com.moduta.fieldops.api.internal.dto.OperationStatusResponse;
import com.moduta.fieldops.application.operation.dto.OperationStatusResult;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-FOP-13 내부 API 응답 변환. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalApiMapper {
    OperationStatusResponse.Station toResponse(OperationStatusResult.Station value);

    List<OperationStatusResponse.Station> toStations(List<OperationStatusResult.Station> values);

    OperationStatusResponse.Center toResponse(OperationStatusResult.Center value);

    List<OperationStatusResponse.Center> toCenters(List<OperationStatusResult.Center> values);

    OperationStatusResponse.Snapshot toResponse(OperationStatusResult.Snapshot value);
}
