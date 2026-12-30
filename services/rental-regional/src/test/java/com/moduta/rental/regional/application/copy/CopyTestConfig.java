package com.moduta.rental.regional.application.copy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.copy.StationSnapshot;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 사본 시험이 함께 쓰는 시계와 자료 */
@TestConfiguration(proxyBeanMethods = false)
public class CopyTestConfig {

    public static final OffsetDateTime START = OffsetDateTime.parse("2026-12-24T09:00:00+09:00");
    public static final String TENANT = "001";
    public static final String BIKE = "001-000001";
    public static final String STATION = "001-S1";
    public static final String KEY = "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=";
    public static final String OTHER_KEY = "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=";

    private static final JsonMapper JSON = new JsonMapper();

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-24T09:00:00");
    }

    @Bean
    CopyFixture copyFixture(JdbcClient jdbc) {
        return new CopyFixture(jdbc);
    }

    public static BikeSnapshot bike(String bikeNo, long version, String status, BikeSnapshot.Reason... reasons) {
        return BikeSnapshot.of(TENANT, bikeNo, version, status, KEY, null, null, List.of(reasons));
    }

    /** 아웃박스가 키 순서를 바꿔 저장하므로 글자가 아니라 값으로 비교한다. */
    public static JsonNode json(String text) {
        return JSON.readTree(text);
    }

    /** 폐기 등으로 키가 없는 자전거 */
    public static BikeSnapshot bikeWithoutKey(String bikeNo, long version, String status) {
        return BikeSnapshot.of(TENANT, bikeNo, version, status, null, null, null, List.of());
    }

    public static BikeSnapshot.Reason reason(String type, @Nullable String basisId, long appliedSeq, boolean isActive) {
        return BikeSnapshot.Reason.of(type, basisId, appliedSeq, isActive);
    }

    public static StationSnapshot station(String stationId, long version, String status, String... beaconIds) {
        return StationSnapshot.of(TENANT, stationId, version, 37.5665, 126.978, status, List.of(beaconIds));
    }

    public static PolicyVersion policy(String versionId, long changeNo, String effectiveAt, int unitFee) {
        return PolicyVersion.of(versionId, changeNo, OffsetDateTime.parse(effectiveAt), 5, unitFee, 5, null, 4, 24);
    }

    public static TenantStatusUpdate tenantEvent(
            String type,
            long changeNo,
            long appliedNo,
            String status,
            @Nullable TenantReservation<Boolean> reservation) {
        return TenantStatusUpdate.fromEvent(
                type,
                changeNo,
                TenantStatusUpdate.applied(appliedNo, status, START, status.equals("ACTIVE")),
                reservation);
    }

    public static TenantReservation<Boolean> stopAt(long reservationNo, String status, OffsetDateTime effectiveAt) {
        return TenantStatusUpdate.reservation(reservationNo, status, effectiveAt, false);
    }

    /** 시험들이 한 시계를 함께 쓰므로, 앞 시험이 옮긴 시각이 남지 않게 한다. */
    public static class ClockReset implements BeforeEachCallback {

        @Override
        public void beforeEach(ExtensionContext context) {
            SpringExtension.getApplicationContext(context)
                    .getBean(MovableClock.class)
                    .moveTo(START.toZonedDateTime());
        }
    }

    public record CopyFixture(JdbcClient jdbc) {

        /** 자전거를 대여소에 놓고 대기로 바꾼다. 재고는 {@link #setStock}으로 따로 넣는다. */
        public void placeIdle(String bikeNo, String stationId) {
            jdbc.sql("UPDATE bike_usage SET usage_status = 'IDLE', current_station_id = ? WHERE bike_no = ?")
                    .param(stationId)
                    .param(bikeNo)
                    .update();
        }

        public void setStock(String stationId, int availableCount, long stockSeq) {
            jdbc.sql("""
                    INSERT INTO station_stock (station_id, available_count, stock_seq, changed_at) VALUES (?, ?, ?, ?)
                    """)
                    .param(stationId)
                    .param(availableCount)
                    .param(stockSeq)
                    .param(START)
                    .update();
        }

        /** bike의 반영을 기다리는 지정 */
        public void restrict(String bikeNo, String reasonType, @Nullable String basisId, long setSeq) {
            jdbc.sql("""
                    INSERT INTO usage_restriction
                        (bike_no, reason_type, basis_id, set_seq, occurred_at, requested_at, next_send_at)
                    VALUES (:bikeNo, :reasonType, :basisId, :setSeq, :now, :now, :now)
                    """)
                    .param("bikeNo", bikeNo)
                    .param("reasonType", reasonType)
                    .param("basisId", basisId)
                    .param("setSeq", setSeq)
                    .param("now", START)
                    .update();
        }

        public Map<String, Object> restriction(String bikeNo, long setSeq) {
            return row(
                    "SELECT * FROM usage_restriction WHERE bike_no = '%s' AND set_seq = %d".formatted(bikeNo, setSeq));
        }

        /** 대여 한 건. {@code status}가 ENDED면 반납으로 끝난 대여다. */
        public void addRental(String rentalId, String bikeNo, @Nullable String userId, String status) {
            addRental(rentalId, bikeNo, KEY, userId, status);
        }

        /** @param deviceKey 대여를 승인한 단말의 공개키 */
        public void addRental(
                String rentalId, String bikeNo, String deviceKey, @Nullable String userId, String status) {
            jdbc.sql("""
                    INSERT INTO rent_request
                        (rent_request_id, user_id, bike_no, device_key, station_id, policy_version, pass_id,
                         ride_minutes, status, approved_at, decision_basis, decided_at)
                    VALUES (:id, :userId, :bikeNo, decode(:deviceKey, 'base64'), '001-S1', 'P1', 'PASS',
                            60, 'CONFIRMED', :now, 'DEVICE_EVENT', :now)
                    """)
                    .param("id", rentalId)
                    .param("userId", userId)
                    .param("bikeNo", bikeNo)
                    .param("deviceKey", deviceKey)
                    .param("now", START)
                    .update();
            boolean isEnded = status.equals("ENDED");
            jdbc.sql("""
                    INSERT INTO rental
                        (rental_id, user_id, bike_no, status, started_at, due_at, pass_id, rent_station_id,
                         ended_at, end_reason, is_late_return)
                    VALUES (:id, :userId, :bikeNo, :status, :now, :due, 'PASS', '001-S1', :endedAt, :endReason, :isLate)
                    """)
                    .param("id", rentalId)
                    .param("userId", userId)
                    .param("bikeNo", bikeNo)
                    .param("status", status)
                    .param("now", START)
                    .param("due", START.plusHours(1))
                    .param("endedAt", isEnded ? START.plusMinutes(10) : null)
                    .param("endReason", isEnded ? "RETURNED" : null)
                    .param("isLate", isEnded ? false : null)
                    .update();
        }

        public Map<String, Object> row(String sql) {
            return jdbc.sql(sql).query().singleRow();
        }

        public List<String> texts(String sql) {
            return jdbc.sql(sql).query(String.class).list();
        }

        public int count(String table) {
            return jdbc.sql("SELECT count(*) FROM " + table)
                    .query(Integer.class)
                    .single();
        }
    }
}
