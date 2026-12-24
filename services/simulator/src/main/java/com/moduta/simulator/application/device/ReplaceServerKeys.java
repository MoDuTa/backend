package com.moduta.simulator.application.device;

import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.simulator.application.device.dto.ReplaceServerKeysCommand;
import com.moduta.simulator.application.device.dto.ServerKeyResult;
import com.moduta.simulator.application.device.mapper.DeviceResultMapper;
import com.moduta.simulator.domain.action.ConsoleAction;
import com.moduta.simulator.domain.action.ConsoleActionRepository;
import com.moduta.simulator.domain.action.ConsoleActionType;
import com.moduta.simulator.domain.action.ConsoleTargetType;
import com.moduta.simulator.domain.serverkey.ServerKeyRepository;
import com.moduta.simulator.domain.serverkey.ServerKeySet;
import com.moduta.simulator.domain.serverkey.ServerKeyStatus;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SIM-01 단말 키 적재 A1. 지자체 하나의 단말 공통 설정을 받은 값으로 모두 바꾼다. */
@Service
@RequiredArgsConstructor
public class ReplaceServerKeys {

    private final ServerKeyRepository serverKeys;
    private final ConsoleActionRepository actions;
    private final DeviceResultMapper mapper;
    private final ModutaProperties deployment;
    private final Clock clock;

    @Transactional
    public ServerKeyResult execute(ReplaceServerKeysCommand command) {
        ServerKeySet keys = ServerKeySet.of(command.getTenantId(), command.getSignKeys(), command.getSealPublicKey());
        serverKeys.replace(keys, command.getOperatorId());
        List<String> signKeyIds = List.copyOf(keys.getSignKeys().keySet());
        actions.insertAll(List.of(new ConsoleAction(
                command.getOperatorId(),
                ConsoleActionType.COMMON_KEY_SET,
                ConsoleTargetType.TENANT,
                command.getTenantId(),
                null,
                Map.of("signKeyIds", signKeyIds),
                OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS))));
        return mapper.toResult(
                new ServerKeyStatus(command.getTenantId(), signKeyIds, true),
                deployment.tenants().contains(command.getTenantId()));
    }
}
