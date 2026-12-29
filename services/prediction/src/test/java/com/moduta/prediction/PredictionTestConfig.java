package com.moduta.prediction;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatusChange;
import com.moduta.prediction.domain.copy.StationSnapshot;
import com.moduta.prediction.domain.copy.TenantStatusUpdate;
import java.math.BigDecimal;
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

/** 시험이 함께 쓰는 시계와 자료 */
@TestConfiguration(proxyBeanMethods = false)
public class PredictionTestConfig {

    public static final OffsetDateTime START = OffsetDateTime.parse("2026-12-29T09:00:00+09:00");
    public static final String TENANT = "001";
    public static final String STATION = "001-S1";

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-29T09:00:00");
    }

    @Bean
    Rows rows(JdbcClient jdbc) {
        return new Rows(jdbc);
    }

    public static StationSnapshot station(String stationId, long version, String status) {
        return StationSnapshot.of(
                TENANT,
                stationId,
                version,
                "대여소 " + version,
                START.plusMinutes(version),
                new BigDecimal("37.5665"),
                new BigDecimal("126.978"),
                12,
                status);
    }

    /** API-TNT-29의 답 */
    public static TenantStatusChange<Boolean> tenant(long appliedNo, String status) {
        return TenantStatusUpdate.fromSource(appliedNo, TenantStatusUpdate.applied(appliedNo, status, START), null);
    }

    /** EV-TNT-02 */
    public static TenantStatusChange<Boolean> tenantEvent(
            String type,
            long changeNo,
            long appliedNo,
            String status,
            @Nullable TenantReservation<Boolean> reservation) {
        return TenantStatusUpdate.fromEvent(
                type, changeNo, TenantStatusUpdate.applied(appliedNo, status, START), reservation);
    }

    public static TenantReservation<Boolean> planned(long reservationNo, String status) {
        return TenantStatusUpdate.reservation(reservationNo, status, START.plusDays(1));
    }

    /** 시험들이 한 시계를 함께 쓰므로, 앞 시험이 옮긴 시각이 남지 않게 한다. */
    static class ClockReset implements BeforeEachCallback {

        @Override
        public void beforeEach(ExtensionContext context) {
            SpringExtension.getApplicationContext(context)
                    .getBean(MovableClock.class)
                    .moveTo(START.toZonedDateTime());
        }
    }

    /** 저장된 행 읽기 */
    public record Rows(JdbcClient jdbc) {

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

        public void run(String sql) {
            jdbc.sql(sql).update();
        }
    }
}
