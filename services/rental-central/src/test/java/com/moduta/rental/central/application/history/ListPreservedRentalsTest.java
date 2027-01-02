package com.moduta.rental.central.application.history;

import static com.moduta.rental.central.application.history.HistoryFixture.OTHER_USER;
import static com.moduta.rental.central.application.history.HistoryFixture.RENT_STATION;
import static com.moduta.rental.central.application.history.HistoryFixture.TENANT;
import static com.moduta.rental.central.application.history.HistoryFixture.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsCommand;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsCommand.ListPreservedRentalsCommandBuilder;
import com.moduta.rental.central.application.history.dto.ListPreservedRentalsResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.history.EndReason;
import com.moduta.rental.central.domain.history.RideHistory;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@HistoryTest
class ListPreservedRentalsTest {

    private static final LocalDate DECEMBER = LocalDate.parse("2026-12-01");

    @Autowired
    ListPreservedRentals listPreservedRentals;

    @Autowired
    HistoryFixture fixture;

    @BeforeEach
    void setUp() {
        fixture.moveTo("2026-12-29T10:00:00");
    }

    @Test
    @DisplayName("F-RNT-12 기본: 넘겨받은 그 지자체의 대여를 시작 시각의 역순으로 주고 이용자는 가린다")
    void listsPreserved() {
        fixture.addRide("001-R1", USER, "2026-12-25T10:00:00");
        fixture.addRide("001-R2", OTHER_USER, "2026-12-26T10:00:00");
        fixture.addRide("001-R3", null, "2026-12-27T10:00:00");
        fixture.addRide("002-R4", USER, "2026-12-26T10:00:00");
        fixture.preserve("001-R1", "001-R2", "001-R3", "002-R4");
        fixture.addRide("001-R5", USER, "2026-12-26T10:00:00");
        fixture.switchToCentral(TENANT);

        ListPreservedRentalsResult result = list(command());

        assertThat(result.items()).extracting(RideHistory::getRideId).containsExactly("001-R3", "001-R2", "001-R1");
        assertThat(result.items())
                .extracting(RideHistory::getUserMasked)
                .containsExactly(null, "0193****2041", "0193****2040");
        assertThat(result.items().getLast().getFeeRevision()).isOne();
        assertThat(result.nextCursor()).isNull();
    }

    @Test
    @DisplayName("API-RNT-26 기간을 보내지 않으면 오늘까지 7일이고 대여를 시작한 한국 날짜로 거른다")
    void usesDefaultPeriod() {
        fixture.addRide("001-R1", USER, "2026-12-23T01:00:00");
        fixture.addRide("001-R2", USER, "2026-12-23T00:59:59");
        fixture.preserve("001-R1", "001-R2");
        fixture.switchToCentral(TENANT);

        assertThat(list(command()).items()).extracting(RideHistory::getRideId).containsExactly("001-R1");
        assertThat(list(command().to(LocalDate.parse("2026-12-22"))).items())
                .extracting(RideHistory::getRideId)
                .containsExactly("001-R2");
    }

    @Test
    @DisplayName("D-RNT-197 1년이 지난 대여도 관리자에게는 그대로 보이고 조회 길이를 제한하지 않는다")
    void showsOldRentals() {
        fixture.addRide("001-R1", USER, "2020-01-05T10:00:00");
        fixture.setFee("001-R1", 1, 0);
        fixture.preserve("001-R1");
        fixture.switchToCentral(TENANT);

        assertThat(list(command().from(LocalDate.parse("2020-01-01"))).items())
                .extracting(RideHistory::getBikeNo)
                .containsExactly("001-000123");
    }

    @ParameterizedTest
    @CsvSource({",,3", "001-S1,,3", "001-S2,,1", "001-S3,,1", "001-S9,,0", ",THEFT_CONVERTED,1", "001-S2,ADMIN_RETURN,0"
    })
    @DisplayName("F-RNT-12 기본: 대여하거나 반납한 대여소와 종료 사유로 거른다")
    void filters(String stationId, EndReason endReason, int count) {
        fixture.addRide("001-R1", USER, "2026-12-25T10:00:00");
        fixture.addRide("001-R2", USER, "2026-12-26T10:00:00");
        fixture.setEndReason("001-R2", "THEFT_CONVERTED", null);
        fixture.addRide("001-R3", USER, "2026-12-27T10:00:00");
        fixture.setEndReason("001-R3", "ADMIN_RETURN", "001-S3");
        fixture.preserve("001-R1", "001-R2", "001-R3");
        fixture.switchToCentral(TENANT);

        assertThat(list(command().stationId(stationId).endReason(endReason)).items())
                .hasSize(count);
    }

    @Test
    @DisplayName("API-RNT-26 다음 쪽을 이어서 읽고, 다른 조건에서 받은 커서는 거절한다")
    void pages() {
        fixture.addRide("001-R1", USER, "2026-12-25T10:00:00");
        fixture.addRide("001-R2", USER, "2026-12-25T10:00:00");
        fixture.addRide("001-R3", USER, "2026-12-26T10:00:00");
        fixture.preserve("001-R1", "001-R2", "001-R3");
        fixture.switchToCentral(TENANT);

        ListPreservedRentalsResult first = list(command().size(2));
        ListPreservedRentalsResult second = list(command().size(2).cursor(first.nextCursor()));

        assertThat(first.items()).extracting(RideHistory::getRideId).containsExactly("001-R3", "001-R2");
        assertThat(second.items()).extracting(RideHistory::getRideId).containsExactly("001-R1");
        assertThat(second.nextCursor()).isNull();
        assertRejected(
                command().stationId(RENT_STATION).cursor(first.nextCursor()), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("F-RNT-12 E1 다른 지자체의 대여소를 조건으로 주면 거절하고, 대여소 번호의 형식이 틀리면 400이다")
    void rejectsOtherTenantStation() {
        fixture.switchToCentral(TENANT);

        assertRejected(command().stationId("002-S1"), RentalErrorCode.RNT_ACCESS_DENIED);
        assertRejected(command().stationId("S1"), RentalErrorCode.RNT_INVALID_REQUEST);
        assertRejected(command().stationId("001-\0"), RentalErrorCode.RNT_INVALID_REQUEST);
        assertRejected(command().from(DECEMBER).to(DECEMBER.minusDays(1)), RentalErrorCode.RNT_INVALID_REQUEST);
    }

    @Test
    @DisplayName("F-RNT-34 5단계 조회를 전환하지 않은 지자체면 '전환 전'으로 답한다")
    void rejectsBeforeSwitch() {
        fixture.addRide("001-R1", USER, "2026-12-25T10:00:00");
        fixture.preserve("001-R1");

        assertRejected(command(), RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
    }

    private void assertRejected(ListPreservedRentalsCommandBuilder command, RentalErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list(command))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(code);
    }

    private static ListPreservedRentalsCommandBuilder command() {
        return ListPreservedRentalsCommand.builder()
                .tenantId(new TenantId(TENANT))
                .size(20);
    }

    private ListPreservedRentalsResult list(ListPreservedRentalsCommandBuilder command) {
        return listPreservedRentals.execute(command.build());
    }
}
