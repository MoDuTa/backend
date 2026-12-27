package com.moduta.station.api.admin.mapper;

import com.moduta.station.api.admin.dto.BeaconResponse;
import com.moduta.station.domain.beacon.BeaconReadRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(nullValueMappingStrategy = org.mapstruct.NullValueMappingStrategy.RETURN_DEFAULT)
public interface BeaconApiMapper {
    BeaconResponse.Device device(BeaconReadRepository.Device source);

    @Mapping(target = "evidenceSummary", expression = "java(source.summary())")
    BeaconResponse.Inspection inspection(BeaconReadRepository.Inspection source);

    default BeaconResponse.Result result(BeaconReadRepository.Result source) {
        return BeaconResponse.Result.builder()
                .inspectionId(source.inspectionId())
                .status(source.status())
                .resolution(source.resolution())
                .closedAt(source.closedAt() == null ? null : korea(source.closedAt()))
                .build();
    }

    BeaconResponse.Item item(BeaconReadRepository.View source);

    default BeaconResponse.Detail detail(BeaconReadRepository.Detail source) {
        var item = item(source.site());
        return BeaconResponse.Detail.builder()
                .stationId(item.getStationId())
                .stationName(item.getStationName())
                .latitude(item.getLatitude())
                .longitude(item.getLongitude())
                .beacons(item.getBeacons())
                .openInspections(item.getOpenInspections())
                .selectedInspection(source.selectedInspection() == null ? null : result(source.selectedInspection()))
                .build();
    }

    default OffsetDateTime korea(OffsetDateTime value) {
        return value.withOffsetSameInstant(ZoneOffset.ofHours(9));
    }
}
