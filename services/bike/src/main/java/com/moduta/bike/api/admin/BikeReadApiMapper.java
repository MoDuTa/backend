package com.moduta.bike.api.admin;

import com.moduta.bike.application.BikeLookup;
import com.moduta.bike.domain.BikeReadRepository;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-BIK-02 지자체와 중앙 관리자 응답을 서로 다른 형식으로 변환한다. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface BikeReadApiMapper {
    BikeResponses.Item toItem(BikeLookup.Item row);

    List<BikeResponses.Item> toItems(List<BikeLookup.Item> rows);

    BikeResponses.Counts toCounts(BikeReadRepository.Counts counts);

    List<BikeResponses.Binding> toBindings(List<BikeReadRepository.Binding> bindings);

    default BikeResponses.Detail toDetail(BikeLookup.Detail detail) {
        var item = toItem(detail.item());
        return new BikeResponses.Detail(
                item.bikeNo(),
                item.tenantId(),
                item.bikeType(),
                item.operationStatus(),
                item.reasons(),
                detail.currentBindingId(),
                toBindings(detail.blockableBindings()),
                detail.replaceableAt());
    }

    default BikeResponses.Central toCentral(BikeLookup.Item row) {
        return new BikeResponses.Central(
                row.bikeNo(),
                row.operationStatus(),
                row.reasons().stream()
                        .map(BikeReadRepository.Reason::reasonType)
                        .distinct()
                        .toList());
    }
}
