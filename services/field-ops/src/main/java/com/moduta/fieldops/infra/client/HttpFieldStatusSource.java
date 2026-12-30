package com.moduta.fieldops.infra.client;

import static com.moduta.fieldops.infra.client.SourcePage.text;

import com.moduta.fieldops.application.port.FieldStatusSource;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-FOP-09 API-RNT-39·API-RPT-13 동기 조회 구현체. */
@Component
@RequiredArgsConstructor
public class HttpFieldStatusSource implements FieldStatusSource {
    private static final int REPORT_PAGE_SIZE = 500;
    private static final String BIKE_NO_PATTERN = "^[0-9]{3}-[0-9]{6}$";
    private static final BigDecimal MIN_LAT = BigDecimal.valueOf(-90);
    private static final BigDecimal MAX_LAT = BigDecimal.valueOf(90);
    private static final BigDecimal MIN_LON = BigDecimal.valueOf(-180);
    private static final BigDecimal MAX_LON = BigDecimal.valueOf(180);

    private final RentalHttpClient rental;
    private final ReportHttpClient report;

    @Override
    public FieldStatusSnapshot readFieldStatus() {
        JsonNode response = rental.fieldStatus();
        JsonNode data = response.path("data");
        if (!data.isObject()) {
            throw new IllegalArgumentException("현장 현황 응답 data 누락");
        }
        OffsetDateTime baseAt = time(data, "baseAt");

        JsonNode stationsNode = data.path("stations");
        JsonNode stationTargetsNode = data.path("stationTargets");
        JsonNode outsideTargetsNode = data.path("outsideTargets");
        if (!stationsNode.isArray() || !stationTargetsNode.isArray() || !outsideTargetsNode.isArray()) {
            throw new IllegalArgumentException("현장 현황 목록 형식 오류");
        }

        List<StationStock> stations = new ArrayList<>();
        for (JsonNode item : stationsNode) {
            String stationId = text(item, "stationId");
            int availableCount = nonNegativeInt(item, "availableCount");
            stations.add(new StationStock(stationId, availableCount));
        }

        List<StationRecoveryTarget> stationTargets = new ArrayList<>();
        for (JsonNode item : stationTargetsNode) {
            String bikeNo = bikeNo(item);
            String stationId = text(item, "stationId");
            String reason = reason(item);
            stationTargets.add(new StationRecoveryTarget(bikeNo, stationId, reason));
        }

        List<OutsideRecoveryTarget> outsideTargets = new ArrayList<>();
        for (JsonNode item : outsideTargetsNode) {
            String bikeNo = bikeNo(item);
            String reason = reason(item);
            BigDecimal latitude = coordinate(item, "latitude", MIN_LAT, MAX_LAT);
            BigDecimal longitude = coordinate(item, "longitude", MIN_LON, MAX_LON);
            OffsetDateTime locatedAt = time(item, "locatedAt");
            outsideTargets.add(new OutsideRecoveryTarget(bikeNo, reason, latitude, longitude, locatedAt));
        }

        return new FieldStatusSnapshot(baseAt, stations, stationTargets, outsideTargets);
    }

    @Override
    public List<RecoveryReport> readRecoveryReports() {
        List<RecoveryReport> rows = new ArrayList<>();
        var seen = new HashSet<String>();
        String cursor = null;
        do {
            SourcePage page = SourcePage.read(report.recoveryTargets(cursor, REPORT_PAGE_SIZE), seen);
            if (page.data().size() > REPORT_PAGE_SIZE) {
                throw new IllegalArgumentException("회수 신고 페이지 크기 초과");
            }
            for (JsonNode item : page.data()) {
                String reportId = text(item, "reportId");
                if (reportId.length() > 40) {
                    throw new IllegalArgumentException("신고 번호 길이 초과");
                }
                String bikeNo = bikeNo(item);
                String contentSummary = text(item, "contentSummary");
                OffsetDateTime receivedAt = time(item, "receivedAt");
                rows.add(new RecoveryReport(reportId, bikeNo, contentSummary, receivedAt));
            }
            cursor = page.next();
        } while (cursor != null);
        return rows;
    }

    private static String bikeNo(JsonNode item) {
        String value = text(item, "bikeNo");
        if (!value.matches(BIKE_NO_PATTERN)) {
            throw new IllegalArgumentException("잘못된 자전거 번호: " + value);
        }
        return value;
    }

    private static String reason(JsonNode item) {
        String value = text(item, "reason");
        if (value.length() > 30) {
            throw new IllegalArgumentException("회수 사유 길이 초과");
        }
        return value;
    }

    private static int nonNegativeInt(JsonNode item, String field) {
        JsonNode value = item.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0) {
            throw new IllegalArgumentException("정수 항목 오류: " + field);
        }
        return value.asInt();
    }

    private static BigDecimal coordinate(JsonNode item, String field, BigDecimal min, BigDecimal max) {
        JsonNode value = item.path(field);
        if (!value.isNumber()) {
            throw new IllegalArgumentException("좌표 항목 오류: " + field);
        }
        BigDecimal number = value.decimalValue();
        if (number.compareTo(min) < 0 || number.compareTo(max) > 0) {
            throw new IllegalArgumentException("좌표 범위 오류: " + field);
        }
        return number;
    }

    private static OffsetDateTime time(JsonNode item, String field) {
        return OffsetDateTime.parse(text(item, field));
    }
}
