package com.moduta.prediction.domain.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** 운행 현황(API-FOP-40)의 값 확인. 어긋난 센터만 뺀다. */
class OpsReportTest {

    private static final OffsetDateTime AT = OffsetDateTime.parse("2026-12-29T08:27:10.123456789+09:00");

    private static OpsCenterReport.Station station(String id) {
        return new OpsCenterReport.Station(id, 1, 0, false, true, AT);
    }

    private static OpsCenterReport center(String id, OpsCenterReport.Station... stations) {
        return new OpsCenterReport(id, AT, 42L, 3, 1, 12, 2, -4, Arrays.asList(stations));
    }

    private static List<String> accepted(OpsCenterReport... reports) {
        return OpsReport.of("001", Arrays.asList(reports)).centers().stream()
                .map(OpsCenter::centerId)
                .toList();
    }

    @Test
    @DisplayName("F-PRD-05 2단계 남은 적재 공간은 음수일 수 있고, 시각은 DB에 남는 만큼만 쓴다")
    void acceptsCenter() {
        OpsReport report = OpsReport.of("001", List.of(center("C1", station("001-S1")), center("C2")));
        assertThat(report.rejections()).isEmpty();
        assertThat(report.centers()).hasSize(2);
        assertThat(report.centers().getFirst().freeCapacity()).isEqualTo(-4);
        assertThat(report.centers().getFirst().statusAt().getNano()).isEqualTo(123_456_000);
    }

    static Stream<OpsCenterReport> badCenters() {
        List<OpsCenterReport.Station> stations = List.of(station("001-S1"));
        return Stream.of(
                null,
                center(null),
                new OpsCenterReport("BAD", null, 42L, 3, 1, 12, 2, 0, stations),
                new OpsCenterReport("BAD", AT, null, 3, 1, 12, 2, 0, stations),
                new OpsCenterReport("BAD", AT, -1L, 3, 1, 12, 2, 0, stations),
                new OpsCenterReport("BAD", AT, 42L, 1, 2, 12, 2, 0, stations),
                new OpsCenterReport("BAD", AT, 42L, 3, 1, -1, 2, 0, stations),
                new OpsCenterReport("BAD", AT, 42L, 3, 1, 12, 2, null, stations),
                new OpsCenterReport("BAD", AT, 42L, 3, 1, 12, 2, 0, null),
                center("BAD", (OpsCenterReport.Station) null),
                center("BAD", station("002-S1")),
                center("BAD", station("001-S1"), station("001-S1")),
                center("BAD", new OpsCenterReport.Station("001-S1", null, 0, false, false, null)),
                center("BAD", new OpsCenterReport.Station("001-S1", 0, -1, false, false, null)),
                center("BAD", new OpsCenterReport.Station("001-S1", 0, 0, null, false, null)),
                center("BAD", new OpsCenterReport.Station("001-S1", 0, 0, false, null, null)));
    }

    @ParameterizedTest
    @MethodSource("badCenters")
    @DisplayName("F-PRD-05 2단계 값이 비었거나 규칙에 어긋난 센터만 빼고 나머지는 쓴다")
    void rejectsBadCenter(OpsCenterReport bad) {
        OpsReport report = OpsReport.of("001", Arrays.asList(bad, center("GOOD", station("001-S9"))));
        assertThat(report.centers()).extracting(OpsCenter::centerId).containsExactly("GOOD");
        assertThat(report.rejections()).hasSize(1);
    }

    @Test
    @DisplayName("D-PRD-33 같은 센터가 두 번 오거나 두 센터가 같은 대여소를 담으면 어느 쪽이 맞는지 몰라 모두 뺀다")
    void rejectsConflicts() {
        assertThat(accepted(center("C1"), center("C1"), center("C2"))).containsExactly("C2");
        assertThat(accepted(
                        center("C1", station("001-S1")),
                        center("C2", station("001-S1"), station("001-S2")),
                        center("C3", station("001-S3"))))
                .containsExactly("C3");
    }
}
