package com.moduta.policy;

import static com.moduta.policy.domain.PolicyError.POL_INVALID_INPUT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.policy.domain.MonthlyOperatingHours;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-07 지자체 운영 정책 등록·예약 관리, D-POL-12 월별 운영시간 */
class MonthlyOperatingHoursTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String JAN = """
            {"month":1,"startTime":"07:00","endTime":"20:00"}""";
    private static final String JUN = """
            {"month":6,"startTime":"06:00","endTime":"22:00"}""";
    private static final String JUL = """
            {"month":7,"startTime":"05:00","endTime":"23:00"}""";
    private static final String DEC = """
            {"month":12,"startTime":"22:00","endTime":"02:00"}""";

    private static final String CLOSED_JAN = """
            {"month":1,"isClosed":true}""";

    private static JsonNode hours(String... entries) {
        return JSON.readTree("[" + String.join(",", entries) + "]");
    }

    @Test
    @DisplayName("F-POL-07 입력 순서가 달라도 버전의 월별 운영시간을 월 오름차순으로 정리한다")
    void normalizesWithoutChangingInput() {
        var submitted = hours(DEC, JUN, JAN);
        var normalized = MonthlyOperatingHours.normalize(submitted);
        assertThat(normalized).isEqualTo(hours(JAN, JUN, DEC));
        assertThat(submitted).isEqualTo(hours(DEC, JUN, JAN));
        assertThat(MonthlyOperatingHours.normalize(normalized)).isEqualTo(normalized);
        assertThat(MonthlyOperatingHours.normalize(hours())).isEqualTo(hours());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "13", "4294967297", "1.5", "1.0", "\"1\"", "null", "true"})
    @DisplayName("F-POL-07 E3 월은 1~12 사이의 정수만 받는다")
    void rejectsInvalidMonth(String value) {
        invalid(hours(JAN.replace("\"month\":1", "\"month\":" + value)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "null",
                "{}",
                "[null]",
                "[1]",
                "[{}]",
                "[{\"month\":1,\"startTime\":\"06:00\"}]",
                "[{\"month\":1,\"startTime\":null,\"endTime\":\"22:00\"}]",
                "[{\"month\":1,\"startTime\":\"06:00\",\"endTime\":true}]",
                "[{\"month\":1,\"startTime\":\"06:00\",\"endTime\":\"22:00\",\"other\":0}]"
            })
    @DisplayName("F-POL-07 E3 운영시간을 지정한 달에는 월과 시작·종료 시각만 받는다")
    void rejectsMalformedHours(String value) {
        invalid(JSON.readTree(value));
    }

    @ParameterizedTest
    @CsvSource({
        "6:00,22:00",
        "24:00,02:00",
        "25:00,01:00",
        "06:60,22:00",
        "06:00,24:01",
        "06:00,06:00",
        "06:00,22:00:00",
        "06:00,22:00Z"
    })
    @DisplayName("F-POL-07 E3 분 단위 시각 범위와 시작·종료가 다른지 확인한다")
    void rejectsInvalidTimes(String start, String end) {
        invalid(hours(JUN.replace("06:00", start).replace("22:00", end)));
    }

    @Test
    @DisplayName("F-POL-07 E3 같은 달에 서로 다른 시간을 지정해도 중복 월로 거절한다")
    void rejectsDuplicateMonths() {
        invalid(hours(JAN, JUL, JAN.replace("20:00", "21:00")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"month\":1}",
                "{\"isClosed\":true}",
                "{\"month\":13,\"isClosed\":true}",
                "{\"month\":1,\"isClosed\":null}",
                "{\"month\":1,\"isClosed\":false}",
                "{\"month\":1,\"isClosed\":\"true\"}",
                "{\"month\":1,\"isClosed\":1}",
                "{\"month\":1,\"isClosed\":true,\"startTime\":null}",
                "{\"month\":1,\"isClosed\":true,\"endTime\":\"24:00\"}",
                "{\"month\":1,\"isClosed\":true,\"startTime\":\"06:00\",\"endTime\":\"22:00\"}",
                "{\"month\":1,\"isClosed\":false,\"startTime\":\"06:00\",\"endTime\":\"22:00\"}",
                "{\"month\":1,\"isClosed\":true,\"extra\":0}"
            })
    @DisplayName("F-POL-07 E3 휴무는 월과 참인 isClosed만 받고 시각을 함께 받지 않는다")
    void rejectsInvalidClosure(String slot) {
        invalid(hours(slot));
    }

    @Test
    @DisplayName("F-POL-07 E3 휴무와 시간 지정이 겹치거나 같은 달의 휴무가 중복되면 거절한다")
    void rejectsDuplicateClosure() {
        invalid(hours(JAN, CLOSED_JAN));
        invalid(hours(CLOSED_JAN, CLOSED_JAN));
    }

    @Test
    @DisplayName("F-POL-07 A2 휴무 지정과 시간 변경, 24시간 운영으로 복귀할 때 다른 달을 보존한다")
    void closeAndReopen() {
        var closed = MonthlyOperatingHours.apply(hours(JAN, JUN), hours(CLOSED_JAN), List.of(1));
        assertThat(closed).isEqualTo(hours(CLOSED_JAN, JUN));
        assertThat(MonthlyOperatingHours.normalize(hours(JUN, CLOSED_JAN))).isEqualTo(closed);
        assertThat(MonthlyOperatingHours.previousValuesDiffer(hours(JAN, JUN), closed, List.of(1)))
                .isTrue();
        assertThat(MonthlyOperatingHours.previousValuesDiffer(hours(JAN, JUN), closed, List.of(6)))
                .isFalse();
        assertThat(MonthlyOperatingHours.apply(closed, hours(JAN), List.of(1))).isEqualTo(hours(JAN, JUN));
        assertThat(MonthlyOperatingHours.apply(closed, hours(), List.of(1))).isEqualTo(hours(JUN));
    }

    @Test
    @DisplayName("F-POL-07 S1 앞 예약의 휴무를 취소하면 뒤 예약은 그 달의 원래 운영시간을 이어받는다")
    void cancelClosure() {
        var original = hours(JAN);
        var closed = MonthlyOperatingHours.apply(original, hours(CLOSED_JAN), List.of(1));
        var later = MonthlyOperatingHours.apply(closed, hours(CLOSED_JAN, JUL), List.of(7));
        assertThat(MonthlyOperatingHours.apply(original, later, List.of(7))).isEqualTo(hours(JAN, JUL));
    }

    private static void invalid(JsonNode value) {
        assertThatThrownBy(() -> MonthlyOperatingHours.normalize(value))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(POL_INVALID_INPUT));
    }

    @Test
    @DisplayName("F-POL-07 A2 직접 바꿀 달 중 시간표에 없는 달만 24시간 운영으로 돌린다")
    void clearsOnlyExplicitlySelectedMonths() {
        var prior = hours(JAN, JUN, DEC);
        var applied = MonthlyOperatingHours.apply(prior, hours(JUL, DEC), List.of(6, 7));
        assertThat(applied).isEqualTo(hours(JAN, JUL, DEC));
        assertThat(prior).isEqualTo(hours(JAN, JUN, DEC));
        assertThat(MonthlyOperatingHours.previousValuesDiffer(prior, applied, List.of(6)))
                .isTrue();
        assertThat(MonthlyOperatingHours.previousValuesDiffer(prior, applied, List.of(7)))
                .isTrue();
        assertThat(MonthlyOperatingHours.previousValuesDiffer(prior, applied, List.of(1, 12)))
                .isFalse();
        assertThat(MonthlyOperatingHours.apply(prior, hours(), List.of())).isEqualTo(prior);
    }

    @Test
    @DisplayName("F-POL-07 S1 6월 예약을 취소하면 뒤의 7월 예약이 이어받은 6월 시간을 되살리지 않는다")
    void cancellationRecalculatesLaterReservationFromItsDirectMonths() {
        var original = hours(JAN);
        var first = MonthlyOperatingHours.apply(original, hours(JAN, JUN), List.of(6));
        var second = MonthlyOperatingHours.apply(first, hours(JAN, JUN, JUL), List.of(7));
        assertThat(second).isEqualTo(hours(JAN, JUN, JUL));
        var restored = MonthlyOperatingHours.apply(original, second, List.of(7));
        assertThat(restored).isEqualTo(hours(JAN, JUL));
        assertThat(MonthlyOperatingHours.previousValuesDiffer(first, original, List.of(7)))
                .isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "2027-06-01T05:59:59+09:00,false",
        "2027-06-01T06:00:00+09:00,true",
        "2027-06-01T21:59:59+09:00,true",
        "2027-06-01T22:00:00+09:00,false",
        "2027-06-30T20:00:00Z,true",
        "2027-12-15T01:59:59+09:00,true",
        "2027-12-15T02:00:00+09:00,false",
        "2027-12-15T22:00:00+09:00,true",
        "2027-12-31T14:59:59Z,true",
        "2027-12-31T15:00:00Z,false",
        "2028-01-01T01:00:00+09:00,false",
        "2028-02-29T00:00:00+09:00,true",
        "2028-02-29T23:59:59+09:00,true",
        "2028-06-01T22:00:00+09:00,false",
        "2028-08-31T23:59:59+09:00,true"
    })
    @DisplayName("D-POL-12 사본은 한국 시간으로 매년 반복하며 시작 포함·종료 제외와 월 경계를 구별한다")
    void snapshotRepresentsHoursAtSeoulTime(String instant, boolean expected) {
        var schedule = MonthlyOperatingHours.normalize(
                hours(DEC, JAN, JUL, JUN, "{\"month\":8,\"startTime\":\"16:00\",\"endTime\":\"24:00\"}"));
        assertThat(inOperatingHours(schedule, Instant.parse(instant))).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "2027-12-31T14:59:59Z,true",
        "2027-12-31T15:00:00Z,false",
        "2028-01-31T23:59:59+09:00,false",
        "2028-02-01T00:00:00+09:00,true",
        "2029-01-15T12:00:00+09:00,false"
    })
    @DisplayName("D-POL-12 한 달 휴무는 직전 달의 심야 영업과 무관하게 한국 시간으로 매년 반복한다")
    void closureAtMonthBoundary(String instant, boolean expected) {
        var schedule = MonthlyOperatingHours.normalize(hours(DEC, CLOSED_JAN));
        assertThat(inOperatingHours(schedule, Instant.parse(instant))).isEqualTo(expected);
    }

    // EV-POL-01·API-POL-19로 전달할 값의 의미를 확인한다. 실제 대여 승인은 지역 rental이 맡는다.
    private static boolean inOperatingHours(JsonNode schedule, Instant instant) {
        var local = instant.atZone(ZoneId.of("Asia/Seoul"));
        var time = local.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT));
        for (var slot : schedule) {
            if (slot.path("month").asInt() != local.getMonthValue()) continue;
            if (slot.has("isClosed")) return false;
            var start = slot.path("startTime").asString();
            var end = slot.path("endTime").asString();
            boolean afterStart = time.compareTo(start) >= 0;
            boolean beforeEnd = time.compareTo(end) < 0;
            return start.compareTo(end) < 0 ? afterStart && beforeEnd : afterStart || beforeEnd;
        }
        return true;
    }
}
