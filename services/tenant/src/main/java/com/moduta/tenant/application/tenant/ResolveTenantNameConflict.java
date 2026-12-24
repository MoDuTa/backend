package com.moduta.tenant.application.tenant;

import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-TNT-15 지자체 기본 정보 목록 조회 E3. 이름 충돌을 한 번 정정하고 재발하면 ROOT에 알린다. */
@Service
public class ResolveTenantNameConflict {
    private final JdbcClient jdbc;
    private final TenantEvents events;
    private final DatabaseTime time;
    private final Duration alertValidity;

    ResolveTenantNameConflict(
            JdbcClient jdbc,
            TenantEvents events,
            DatabaseTime time,
            @Value("${moduta.tenant.name-alert-validity:24h}") Duration alertValidity) {
        if (!alertValidity.isPositive()) throw new IllegalArgumentException("이름 충돌 경보 유효기간은 양수여야 합니다");
        this.jdbc = jdbc;
        this.events = events;
        this.time = time;
        this.alertValidity = alertValidity;
    }

    public record Command(String tenantId, long infoChangeNo, UUID eventId) {}

    @Transactional
    public void execute(Command command) {
        String id = command.tenantId();
        // EventProcessor가 먼저 중복을 거른다. 함수가 잡은 지자체 행 잠금은 발행 기록을 저장할 때까지 유지한다.
        String action = jdbc.sql("SELECT apply_name_conflict(?, ?, ?)")
                .params(id, command.infoChangeNo(), command.eventId())
                .query(String.class)
                .single();
        if (action.equals("IGNORE")) return;

        String name = jdbc.sql("SELECT tenant_name FROM tenant WHERE tenant_id=?")
                .param(id)
                .query(String.class)
                .single();
        // 의심스러운 원본은 정정·경보와 중복 기록까지 되돌려 담당자가 확인한 뒤 재처리할 수 있게 한다.
        if (name.isBlank()) throw new IllegalStateException("지자체 이름 원본 확인 필요");
        switch (action) {
            case "CORRECT" -> events.edit(new TenantEvents.Edit(id, name, command.infoChangeNo() + 1, List.of()));
            case "NAME_ALERT" -> events.nameConflictAlert(id, command.infoChangeNo(), time.now(), alertValidity);
            default -> throw new IllegalStateException("알 수 없는 지자체 이름 충돌 처리 결과");
        }
    }
}
