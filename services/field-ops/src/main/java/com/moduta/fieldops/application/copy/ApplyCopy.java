package com.moduta.fieldops.application.copy;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.fieldops.domain.area.StationTransfers;
import com.moduta.fieldops.domain.copy.CopyTarget;
import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 이벤트와 일일 대조에서 같은 조건으로 원본 버전을 확인하고 지역 업무 상태를 보존한다. */
@Service
@RequiredArgsConstructor
public class ApplyCopy {
    private final JdbcClient jdbc;
    private final DeploymentNames names;
    private final StationTransfers transfers;

    @Transactional
    public void execute(CopyTarget target, JsonNode row) {
        String tenant = names.tenantId().orElseThrow().value();
        if (!tenant.equals(text(row, "tenantId"))) throw invalid();
        String id = text(row, target.key);
        long version = number(row, target.version);
        if (id.length() > 40 || (version < 1 && target != CopyTarget.DRIVER)) throw invalid();
        switch (target) {
            case STATION -> {
                if (!id.startsWith(tenant + "-") || id.length() != 40) throw invalid();
                station(row, id, version);
            }
            case CENTER -> center(row, id, version);
            case DRIVER -> driver(row, id, version);
        }
    }

    private void center(JsonNode row, String id, long version) {
        if (!id.matches("[a-f0-9]{8}-[a-f0-9]{4}-7[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")) throw invalid();
        jdbc.sql("""
                insert into center_copy(center_id,center_version,center_name,address,latitude,longitude,use_status)
                values(?,?,?,?,?,?,?) on conflict(center_id) do update set center_version=excluded.center_version,
                center_name=excluded.center_name,address=excluded.address,latitude=excluded.latitude,
                longitude=excluded.longitude,use_status=excluded.use_status
                where center_copy.center_version<excluded.center_version
                """)
                .params(
                        id,
                        version,
                        text(row, "centerName"),
                        text(row, "address"),
                        coordinate(row, "latitude"),
                        coordinate(row, "longitude"),
                        text(row, "useStatus"))
                .update();
        jdbc.sql("insert into center_state(center_id) values(?) on conflict do nothing")
                .param(id)
                .update();
    }

    private void station(JsonNode row, String id, long version) {
        transfers.lockRegions(false);
        int count = jdbc.sql("""
                insert into station_copy(station_id,station_version,district_code,admin_dong_code,latitude,longitude,rack_count,status)
                values(?,?,?,?,?,?,?,?) on conflict(station_id) do update set station_version=excluded.station_version,
                district_code=excluded.district_code,admin_dong_code=excluded.admin_dong_code,
                latitude=excluded.latitude,longitude=excluded.longitude,rack_count=excluded.rack_count,status=excluded.status
                where station_copy.station_version<excluded.station_version
                """)
                .params(
                        id,
                        version,
                        text(row, "districtCode"),
                        text(row, "adminDongCode"),
                        coordinate(row, "latitude"),
                        coordinate(row, "longitude"),
                        number(row, "rackCount"),
                        text(row, "status"))
                .update();
        if (count == 1) transfers.refresh(List.of(id), null);
    }

    private void driver(JsonNode row, String id, long version) {
        jdbc.sql("select driver_id from driver where driver_id=? for update")
                .param(id)
                .query(String.class)
                .optional();
        var resumed = row.path("lastResumedStopRequestId");
        String stop = resumed.isString() ? resumed.asString() : null;
        // 사본 갱신이 성공한 경우에만 동일한 중지 요청 번호의 허용 이력과 잠금을 함께 푼다.
        jdbc.sql("""
                with changed as (
                insert into driver(driver_id,account_version,driver_name,account_status)
                values(:id,:version,:name,:status) on conflict(driver_id) do update set
                account_version=excluded.account_version,driver_name=excluded.driver_name,account_status=excluded.account_status,
                lock_status=case when driver.stop_request_id=:stop then 'NORMAL' else driver.lock_status end,
                stop_request_id=case when driver.stop_request_id=:stop then null else driver.stop_request_id end
                where driver.account_version<excluded.account_version returning driver_id
                )
                update driver_stop_lock l set status='RELEASED',released_at=now(),released_version=:version
                from changed c where c.driver_id=l.driver_id and l.stop_request_id=:stop and l.status='LOCKED'
                and exists (select 1 from driver d where d.driver_id=l.driver_id and d.stop_request_id=:stop)
                """)
                .param("id", id)
                .param("version", version)
                .param("name", text(row, "name"))
                .param("status", text(row, "accountStatus"))
                .param("stop", stop)
                .update();
    }

    private static String text(JsonNode row, String key) {
        var value = row.path(key);
        if (!value.isString() || value.asString().isBlank()) throw invalid();
        return value.asString();
    }

    private static long number(JsonNode row, String key) {
        var value = row.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 0) throw invalid();
        return value.asLong();
    }

    private static BigDecimal coordinate(JsonNode row, String key) {
        var value = row.path(key);
        if (!value.isNumber()) throw invalid();
        return value.decimalValue();
    }

    private static UnreadableEventException invalid() {
        return new UnreadableEventException("사본 대상 지역 또는 필수 항목 오류");
    }
}
