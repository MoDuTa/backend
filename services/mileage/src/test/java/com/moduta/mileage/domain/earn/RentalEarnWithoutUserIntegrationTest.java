package com.moduta.mileage.domain.earn;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.testsupport.IntegrationTest;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@SpringBootTest
class RentalEarnWithoutUserIntegrationTest {

    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-000000015401";
    private static final LocalDate RECORD_DATE = LocalDate.of(2026, 12, 1);

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EarnReconcileRepository earnReconcileRepository;

    @Test
    @DisplayName("F-MIL-12 3단계, D-MIL-50 탈퇴한 이용자로 처리를 끝낸 대여는 회원 번호 없이 저장되고 대조 건수에 들어간다")
    void savesWithdrawnRentalWithoutUser() {
        insertWithoutUser("DONE", "WITHDRAWN");

        assertThat(earnReconcileRepository.countFirstByDate("001", RECORD_DATE)).isEqualTo(1);
    }

    @ParameterizedTest(name = "status={0}, skip_reason={1}")
    @CsvSource({"WAITING,", "DONE,", "DONE,NOT_RETURN"})
    @DisplayName("D-MIL-50 적립 대기이거나 사유가 없거나 다른 사유면 회원 번호를 비울 수 없다")
    void rejectsOtherRentalWithoutUser(String status, @Nullable String skipReason) {
        assertThatThrownBy(() -> insertWithoutUser(status, skipReason))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_earn_user");
    }

    private void insertWithoutUser(String status, @Nullable String skipReason) {
        jdbc.sql("""
                        INSERT INTO rental_earn (
                            rental_id, tenant_id, user_id, status, is_waiting_budget, received_at, source,
                            first_received_at, first_record_date, first_end_reason, end_reason, is_late_return,
                            ride_started_at, rent_station_id, skip_reason, rent_paid, return_paid, processed_at
                        )
                        SELECT :rentalId, '001', NULL, :status, NOT s.is_done, now(), 'RECONCILE',
                               now(), :recordDate, 'RETURNED', 'RETURNED', false,
                               now(), '001-S1', :skipReason,
                               CASE WHEN s.is_done THEN 0 END, CASE WHEN s.is_done THEN 0 END,
                               CASE WHEN s.is_done THEN now() END
                        FROM (SELECT :status = 'DONE' AS is_done) s
                        """)
                .param("rentalId", RENTAL)
                .param("status", status)
                .param("recordDate", RECORD_DATE)
                .param("skipReason", skipReason)
                .update();
    }
}
