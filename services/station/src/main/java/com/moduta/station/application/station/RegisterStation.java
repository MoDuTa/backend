package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.idempotency.IdempotentExecutor;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import com.moduta.station.application.station.dto.RegisterStationCommand;
import com.moduta.station.application.station.dto.RegisterStationResult;
import com.moduta.station.domain.station.Station;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationInfo;
import com.moduta.station.domain.station.StationWriteRepository;
import com.moduta.station.domain.station.StationWriteRepository.Registration;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-03 관리자 대여소 신규 등록. 공통 키가 만료돼도 최초 변경 이력을 기준으로 재응답한다. */
@Service
@RequiredArgsConstructor
public class RegisterStation {
    private static final String API = "API-STN-07";
    private final IdempotentExecutor executor;
    private final DeploymentNames names;
    private final BusinessNumbers numbers;
    private final StationWriteRepository writes;
    private final StationChangeLog history;
    private final StationTenantGuard guard;
    private final JsonMapper json;

    public IdempotentResponse execute(IdempotencyKey key, RegisterStationCommand command) {
        var tenantId = names.tenantId().orElseThrow();
        if (!StationIds.isRequestKey(key.value())) throw new BusinessException(STN_INVALID_INPUT);
        var cached = executor.find(API, key, command);
        if (cached.isPresent()) return cached.get();
        var request = new Registration(key.actor().id(), key.value(), hash(tenantId.value(), command));
        var first = writes.registered(request);
        if (first.isPresent()) return created(first.get());
        StationInfo info = validate(command);

        // 행정구역이나 Tenant 조회가 실패해도 최초 본문만 재시도할 수 있도록 키와 요청 해시를 먼저 커밋한다.
        var claim = executor.execute(API, key, command, () -> IdempotentResponse.temporary(202, null));
        if (claim.isConfirmed()) return claim;
        writes.checkArea(info);
        var approval = guard.registration();

        return executor.execute(API, key, command, () -> {
            guard.lockForRegistration(approval);
            var existing = writes.registered(request);
            if (existing.isPresent()) return created(existing.get());
            writes.checkArea(info);
            Station station = Station.register(numbers.next(tenantId), info);
            history.register(station, request);
            return created(station.getStationId());
        });
    }

    private static StationInfo validate(RegisterStationCommand c) {
        if (c.getStationName() == null
                || c.getAddress() == null
                || c.getLatitude() == null
                || c.getLongitude() == null
                || c.getRackCount() == null) throw new BusinessException(STN_INVALID_INPUT);
        if (c.getDistrictCode() == null || c.getAdminDongCode() == null) throw new BusinessException(STN_INVALID_AREA);
        return new StationInfo(
                c.getStationName(),
                c.getAddress(),
                c.getLatitude(),
                c.getLongitude(),
                c.getDistrictCode(),
                c.getAdminDongCode(),
                c.getRackCount(),
                c.getOperatingHours(),
                c.getClosedDays());
    }

    private String hash(String tenant, RegisterStationCommand command) {
        try {
            byte[] bytes = json.writeValueAsBytes(List.of(API, tenant, command));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static IdempotentResponse created(String id) {
        var result = RegisterStationResult.builder()
                .stationId(id)
                .status("WAIT_INSTALL")
                .stationVersion(1)
                .build();
        return IdempotentResponse.confirmed(201, ApiResponse.of(result));
    }
}
