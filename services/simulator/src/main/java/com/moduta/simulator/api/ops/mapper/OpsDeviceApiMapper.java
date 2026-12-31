package com.moduta.simulator.api.ops.mapper;

import com.moduta.common.core.error.BusinessException;
import com.moduta.simulator.api.ops.dto.BeaconResponse;
import com.moduta.simulator.api.ops.dto.ConsoleActionResponse;
import com.moduta.simulator.api.ops.dto.DestinationRequest;
import com.moduta.simulator.api.ops.dto.DeviceResponse;
import com.moduta.simulator.api.ops.dto.GetReadinessResponse;
import com.moduta.simulator.api.ops.dto.LoadDeviceKeysResponse;
import com.moduta.simulator.api.ops.dto.OperateBikeRequest;
import com.moduta.simulator.api.ops.dto.OperateBikeResponse;
import com.moduta.simulator.api.ops.dto.PlaceBikesRequest;
import com.moduta.simulator.api.ops.dto.PlaceBikesResponse;
import com.moduta.simulator.api.ops.dto.PlaceTenantBikesResponse;
import com.moduta.simulator.api.ops.dto.ReplaceServerKeysRequest;
import com.moduta.simulator.api.ops.dto.ReplaceServerKeysResponse;
import com.moduta.simulator.api.ops.dto.ServerKeyResponse;
import com.moduta.simulator.api.ops.dto.SignKeyRequest;
import com.moduta.simulator.api.ops.dto.SwitchAnomalyRequest;
import com.moduta.simulator.api.ops.dto.SwitchAnomalyResponse;
import com.moduta.simulator.application.device.dto.BeaconResult;
import com.moduta.simulator.application.device.dto.ConsoleActionResult;
import com.moduta.simulator.application.device.dto.DeviceResult;
import com.moduta.simulator.application.device.dto.GetReadinessResult;
import com.moduta.simulator.application.device.dto.LoadDeviceKeysResult;
import com.moduta.simulator.application.device.dto.OperateBikeCommand;
import com.moduta.simulator.application.device.dto.OperateBikeResult;
import com.moduta.simulator.application.device.dto.PlaceBikesCommand;
import com.moduta.simulator.application.device.dto.PlaceBikesResult;
import com.moduta.simulator.application.device.dto.PlaceTenantBikesResult;
import com.moduta.simulator.application.device.dto.ReplaceServerKeysCommand;
import com.moduta.simulator.application.device.dto.ServerKeyResult;
import com.moduta.simulator.application.device.dto.SwitchAnomalyCommand;
import com.moduta.simulator.application.device.dto.SwitchAnomalyResult;
import com.moduta.simulator.domain.SimulatorErrorCode;
import com.moduta.simulator.domain.device.Destination;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** API-SIM-01~09, 11의 요청과 응답. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface OpsDeviceApiMapper {

    LoadDeviceKeysResponse toResponse(LoadDeviceKeysResult result);

    ReplaceServerKeysCommand toCommand(String operatorId, ReplaceServerKeysRequest request);

    ReplaceServerKeysResponse toReplaceResponse(ServerKeyResult result);

    PlaceBikesCommand toCommand(String operatorId, PlaceBikesRequest request);

    PlaceBikesResponse toResponse(PlaceBikesResult result);

    PlaceTenantBikesResponse toResponse(PlaceTenantBikesResult result);

    OperateBikeCommand toCommand(String operatorId, String bikeNo, OperateBikeRequest request);

    OperateBikeResponse toResponse(OperateBikeResult result);

    @Mapping(target = "isEnabled", source = "request.enabled")
    SwitchAnomalyCommand toCommand(String operatorId, SwitchAnomalyRequest request);

    SwitchAnomalyResponse toResponse(SwitchAnomalyResult result);

    default @Nullable Destination toDestination(@Nullable DestinationRequest destination) {
        return destination == null
                ? null
                : new Destination(
                        Objects.requireNonNull(destination.getType()),
                        destination.getStationId(),
                        destination.getLatitude(),
                        destination.getLongitude());
    }

    DeviceResponse toResponse(DeviceResult result);

    BeaconResponse toResponse(BeaconResult result);

    GetReadinessResponse toResponse(GetReadinessResult result);

    ConsoleActionResponse toResponse(ConsoleActionResult result);

    ServerKeyResponse toResponse(ServerKeyResult result);

    /** 키 ID별 공개키로 모은다. 같은 키 ID가 두 번 오면 어느 값이 맞는지 알 수 없어 거절한다(F-SIM-01 E4). */
    default Map<String, String> toSignKeys(@Nullable List<SignKeyRequest> signKeys) {
        Map<String, String> byId = new LinkedHashMap<>();
        for (SignKeyRequest key : Objects.requireNonNull(signKeys)) {
            String id = Objects.requireNonNull(key.getSignKeyId());
            if (byId.put(id, Objects.requireNonNull(key.getSignPublicKey())) != null) {
                throw new BusinessException(SimulatorErrorCode.SIM_INVALID_REQUEST);
            }
        }
        return byId;
    }

    /** DB에서 읽은 시각은 UTC다. 공통 규격대로 한국 시간대로 답한다. */
    default OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }
}
