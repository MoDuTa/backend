package com.moduta.simulator.domain.anomaly;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class AnomalySettingRepositoryCustomImpl implements AnomalySettingRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int turnOnIfAbsent(AnomalySettingId id, String operatorId, OffsetDateTime now) {
        return jdbc.sql("""
                INSERT INTO anomaly_setting (target_type, target_id, anomaly_type, turned_on_at, turned_on_by)
                VALUES (:targetType, :targetId, :anomalyType, :now, :operatorId)
                ON CONFLICT (target_type, target_id, anomaly_type) DO NOTHING
                """)
                .param("targetType", id.targetType().name())
                .param("targetId", id.targetId())
                .param("anomalyType", id.anomalyType().name())
                .param("now", now)
                .param("operatorId", operatorId)
                .update();
    }

    @Override
    public int turnOff(AnomalySettingId id) {
        return jdbc.sql("""
                DELETE FROM anomaly_setting
                WHERE target_type = :targetType AND target_id = :targetId AND anomaly_type = :anomalyType
                """)
                .param("targetType", id.targetType().name())
                .param("targetId", id.targetId())
                .param("anomalyType", id.anomalyType().name())
                .update();
    }
}
