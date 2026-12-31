package com.moduta.simulator.domain.anomaly;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.repository.Repository;

/** 이상 재현 설정(R-SIM-06). */
public interface AnomalySettingRepository
        extends Repository<AnomalySetting, AnomalySettingId>, AnomalySettingRepositoryCustom {

    Optional<AnomalySetting> findById(AnomalySettingId id);

    List<AnomalySetting> findByTargetTypeAndTargetId(AnomalyTargetType targetType, String targetId);

    /** 여러 대상에 켜진 재현. 먼저 켠 것부터다. */
    List<AnomalySetting> findByTargetTypeAndTargetIdInOrderByTurnedOnAtAscAnomalyTypeAsc(
            AnomalyTargetType targetType, Collection<String> targetIds);

    /** 가상 단말에 켜진 재현 전부 */
    default Set<AnomalyType> findDeviceAnomalies(String deviceId) {
        return findByTargetTypeAndTargetId(AnomalyTargetType.DEVICE, deviceId).stream()
                .map(AnomalySetting::getAnomalyType)
                .collect(Collectors.toSet());
    }

    /** 결제 시뮬레이터에 켜진 재현 전부. 한 요청 안에서 판정이 엇갈리지 않게 한 번에 읽는다. */
    default Set<AnomalyType> findPgAnomalies() {
        return findByTargetTypeAndTargetId(AnomalyTargetType.PG, AnomalySetting.PG_TARGET_ID).stream()
                .map(AnomalySetting::getAnomalyType)
                .collect(Collectors.toSet());
    }
}
