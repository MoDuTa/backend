package com.moduta.fieldops.infra.client;

import static com.moduta.fieldops.infra.client.SourcePage.text;

import com.moduta.fieldops.application.port.PredictionPlanSource;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-FOP-09 API-PRD-07 동기 복구 조회 구현체. 실패·NO_PLAN 시 재시도하지 않고 빈 값을 반환한다(E5). */
@Component
@RequiredArgsConstructor
public class HttpPredictionPlanSource implements PredictionPlanSource {
    private static final Logger log = LoggerFactory.getLogger(HttpPredictionPlanSource.class);

    private final PredictionHttpClient client;

    @Override
    public Optional<CenterPlanState> readPlanState(String centerId) {
        JsonNode response;
        try {
            response = client.planState(centerId);
        } catch (RuntimeException e) {
            log.warn("예측 계획 최신 상태 조회(API-PRD-07) 실패 centerId={}: {}", centerId, e.getMessage());
            return Optional.empty();
        }
        if (response == null) {
            return Optional.empty();
        }

        try {
            JsonNode data = response.path("data");
            if (!data.isObject()) {
                return Optional.empty();
            }
            String planStatus = optionalText(data, "planStatus");
            if (!"VALID".equals(planStatus)) {
                return Optional.empty();
            }

            String responseCenterId = optionalText(data, "centerId");
            if (responseCenterId != null && !centerId.equals(responseCenterId)) {
                log.warn("예측 계획 최신 상태 센터 불일치 expected={} actual={}", centerId, responseCenterId);
                return Optional.empty();
            }

            String planId = text(data, "planId");
            if (planId.isBlank() || planId.length() > 80) {
                return Optional.empty();
            }
            JsonNode seqNode = data.path("lastPolicySeq");
            if (!seqNode.isIntegralNumber() || !seqNode.canConvertToLong() || seqNode.asLong() < 1L) {
                return Optional.empty();
            }
            long lastPolicySeq = seqNode.asLong();

            OffsetDateTime validFrom = OffsetDateTime.parse(text(data, "validFrom"));
            OffsetDateTime validUntil = OffsetDateTime.parse(text(data, "validUntil"));
            if (!validFrom.isBefore(validUntil)) {
                return Optional.empty();
            }

            OffsetDateTime targetValidFrom = optionalTime(data, "targetValidFrom");
            OffsetDateTime targetValidUntil = optionalTime(data, "targetValidUntil");

            JsonNode stationsNode = data.path("stations");
            if (!stationsNode.isArray()) {
                return Optional.empty();
            }
            List<StationPlanState> stations = new ArrayList<>(stationsNode.size());
            for (JsonNode item : stationsNode) {
                if (!item.isObject()) {
                    continue;
                }
                String stationId = optionalText(item, "stationId");
                Integer minStock = optionalInt(item, "minStock");
                Integer optimalStock = optionalInt(item, "optimalStock");
                Integer maxStock = optionalInt(item, "maxStock");
                if (stationId == null
                        || stationId.isBlank()
                        || minStock == null
                        || optimalStock == null
                        || maxStock == null) {
                    continue;
                }
                String direction = optionalText(item, "direction");
                Integer truckTargetStock = optionalInt(item, "truckTargetStock");
                stations.add(
                        new StationPlanState(stationId, minStock, optimalStock, maxStock, direction, truckTargetStock));
            }

            return Optional.of(new CenterPlanState(
                    centerId,
                    planId,
                    lastPolicySeq,
                    validFrom,
                    validUntil,
                    targetValidFrom,
                    targetValidUntil,
                    stations));
        } catch (RuntimeException e) {
            log.warn("예측 계획 최신 상태 응답 파싱 오류 centerId={}: {}", centerId, e.getMessage());
            return Optional.empty();
        }
    }

    private static @Nullable String optionalText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static @Nullable Integer optionalInt(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            return null;
        }
        return value.asInt();
    }

    private static @Nullable OffsetDateTime optionalTime(JsonNode node, String field) {
        String raw = optionalText(node, field);
        return raw == null || raw.isBlank() ? null : OffsetDateTime.parse(raw);
    }
}
