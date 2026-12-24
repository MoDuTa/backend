package com.moduta.report.infra.client.rental;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.report.application.port.RentalPort;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.SiteResult;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-RPT-01·03 rental 내부 API 호출 어댑터. Report API 명세서 3.4장 매핑 규칙을 따른다. */
@Component
@RequiredArgsConstructor
class RentalClientAdapter implements RentalPort {

    private static final Logger log = LoggerFactory.getLogger(RentalClientAdapter.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final RentalClient client;
    private final JsonMapper json;

    @Override
    public RentalIntakeOutcome reportUnlockFailure(
            String reportId,
            String reporterId,
            Instant reportedAt,
            UnlockTarget unlockTarget,
            @Nullable String rentRequestId,
            @Nullable String rentalId,
            @Nullable String content,
            @Nullable BigDecimal latitude,
            @Nullable BigDecimal longitude) {
        ObjectNode body = json.createObjectNode()
                .put("reportId", reportId)
                .put("reporterId", reporterId)
                .put("reportedAt", formatKst(reportedAt))
                .put("targetType", unlockTarget == UnlockTarget.TEMP_LOCK ? "RENTAL" : "RENT_REQUEST");
        if (rentRequestId != null) {
            body.put("rentRequestId", rentRequestId);
        }
        if (rentalId != null) {
            body.put("rentalId", rentalId);
        }
        if (content != null) {
            body.put("content", content);
        }
        if (latitude != null && longitude != null) {
            body.put("latitude", latitude);
            body.put("longitude", longitude);
        }
        return invokeIntake(() -> client.reportUnlockFailure(reportId, body), false);
    }

    @Override
    public RentalIntakeOutcome reportReturnFailure(
            String reportId,
            String reporterId,
            Instant reportedAt,
            String rentalId,
            BigDecimal latitude,
            BigDecimal longitude,
            @Nullable String lockedStationId,
            @Nullable String sessionEndEvidence,
            @Nullable String content) {
        ObjectNode body = json.createObjectNode()
                .put("reportId", reportId)
                .put("reporterId", reporterId)
                .put("reportedAt", formatKst(reportedAt))
                .put("rentalId", rentalId)
                .put("latitude", latitude)
                .put("longitude", longitude);
        if (lockedStationId != null) {
            body.put("lockedStationId", lockedStationId);
        }
        if (sessionEndEvidence != null) {
            body.set("sessionEndEvidence", json.readTree(sessionEndEvidence));
        }
        if (content != null) {
            body.put("content", content);
        }
        return invokeIntake(() -> client.reportReturnFailure(reportId, body), false);
    }

    @Override
    public RentalIntakeOutcome reportTheft(String reportId, String rentalId, String reporterId, Instant reportedAt) {
        ObjectNode body = json.createObjectNode()
                .put("reportId", reportId)
                .put("rentalId", rentalId)
                .put("reporterId", reporterId)
                .put("reportedAt", formatKst(reportedAt));
        return invokeIntake(() -> client.reportTheft(reportId, body), true);
    }

    @Override
    public RentalIntakeOutcome reportBreakdown(
            String bikeNo, String reportId, ReportSubType faultType, Instant reportedAt) {
        ObjectNode body = json.createObjectNode()
                .put("reportId", reportId)
                .put("faultType", faultType.name())
                .put("reportedAt", formatKst(reportedAt));
        return invokeIntake(() -> client.reportBreakdown(bikeNo, reportId, body), false);
    }

    @Override
    public RentalDecisionOutcome resolveUserReport(
            String reportId,
            String decisionId,
            HandlingMethod handlingMethod,
            @Nullable String returnStationId,
            @Nullable Instant checkedAt,
            String handlerId) {
        ObjectNode body = json.createObjectNode()
                .put("decisionId", decisionId)
                .put("resolution", mapResolution(handlingMethod))
                .put("handlerId", handlerId);
        if (returnStationId != null) {
            body.put("returnStationId", returnStationId);
        }
        if (checkedAt != null) {
            body.put("checkedAt", formatKst(checkedAt));
        }
        return invokeDecision(() -> client.resolveUserReport(reportId, decisionId, body));
    }

    @Override
    public RentalDecisionOutcome submitSiteCheck(
            String bikeNo,
            String reportId,
            String decisionId,
            SiteResult siteResult,
            Instant checkedAt,
            @Nullable String stationId) {
        ObjectNode body = json.createObjectNode()
                .put("reportId", reportId)
                .put("decisionId", decisionId)
                .put("siteResult", siteResult.name())
                .put("checkedAt", formatKst(checkedAt));
        if (stationId != null) {
            body.put("stationId", stationId);
        }
        return invokeDecision(() -> client.submitSiteCheck(bikeNo, decisionId, body));
    }

    private RentalIntakeOutcome invokeIntake(Supplier<JsonNode> call, boolean theftReport) {
        try {
            JsonNode root = call.get();
            if (root == null) {
                log.warn("rental 호출 응답 본문이 비어 있습니다");
                return RentalIntakeOutcome.unavailable();
            }
            JsonNode data = root.path("data");
            String result = textOrNull(data, "result");
            String rejectCode = textOrNull(data, "rejectCode");
            String bikeNo = theftReport ? textOrNull(data.path("bike"), "bikeNo") : textOrNull(data, "bikeNo");
            if ("ALREADY_PENDING".equals(result)) {
                return RentalIntakeOutcome.rejected(result, "ALREADY_PENDING", bikeNo);
            }
            if ("REJECTED".equals(result)) {
                String code = rejectCode != null ? rejectCode : "REJECTED";
                return RentalIntakeOutcome.rejected(result, code, bikeNo);
            }
            if (result == null) {
                return RentalIntakeOutcome.unavailable();
            }
            boolean isTheftHold = data.path("isTheftHold").asBoolean(false);
            boolean isRidingAtReport = theftReport || isTheftHold;
            return RentalIntakeOutcome.confirmed(result, bikeNo, isTheftHold, isRidingAtReport);
        } catch (RemoteCallException e) {
            Integer status = e.getStatus();
            String code = e.getCode();
            if (code == null || !isExplicitClientRejection(status, code)) {
                log.warn("rental 호출 무응답/일시·인프라 오류 status={} code={}: {}", status, code, e.getMessage());
                return RentalIntakeOutcome.unavailable();
            }
            log.error("rental 호출 예상 외 클라이언트 오류 status={} code={}", status, code);
            return RentalIntakeOutcome.rejected("REJECTED", code, null);
        } catch (RestClientException e) {
            log.warn("rental 호출 응답 해석 실패: {}", e.getMessage());
            return RentalIntakeOutcome.unavailable();
        }
    }

    private RentalDecisionOutcome invokeDecision(Supplier<JsonNode> call) {
        try {
            JsonNode root = call.get();
            if (root == null) {
                log.warn("rental 결정 호출 응답 본문이 비어 있습니다");
                return RentalDecisionOutcome.unavailable();
            }
            JsonNode data = root.path("data");
            String result = textOrNull(data, "result");
            if (result == null) {
                return RentalDecisionOutcome.unavailable();
            }
            String detail = extractDecisionDetail(data);
            if ("REJECTED".equals(result)) {
                String rejectCode = textOrNull(data, "rejectCode");
                return RentalDecisionOutcome.rejected(result, rejectCode != null ? rejectCode : "REJECTED", detail);
            }
            return RentalDecisionOutcome.accepted(result, detail);
        } catch (RemoteCallException e) {
            Integer status = e.getStatus();
            String code = e.getCode();
            if (code == null || !isExplicitClientRejection(status, code)) {
                log.warn("rental 결정 호출 무응답/일시·인프라 오류 status={} code={}: {}", status, code, e.getMessage());
                return RentalDecisionOutcome.unavailable();
            }
            log.error("rental 결정 호출 예상 외 클라이언트 오류 status={} code={}", status, code);
            return RentalDecisionOutcome.rejected("REJECTED", code, null);
        } catch (RestClientException e) {
            log.warn("rental 결정 호출 응답 해석 실패: {}", e.getMessage());
            return RentalDecisionOutcome.unavailable();
        }
    }

    private @Nullable String extractDecisionDetail(JsonNode data) {
        ObjectNode detail = json.createObjectNode();
        copyIfPresent(data, detail, "rental");
        copyIfPresent(data, detail, "fee");
        copyIfPresent(data, detail, "bike");
        copyIfPresent(data, detail, "acceptedDecisionId");
        copyIfPresent(data, detail, "acceptedResolution");
        return detail.isEmpty() ? null : detail.toString();
    }

    private static void copyIfPresent(JsonNode source, ObjectNode target, String field) {
        JsonNode value = source.get(field);
        if (value != null && !value.isNull()) {
            target.set(field, value);
        }
    }

    private static String mapResolution(HandlingMethod method) {
        return switch (method) {
            case RETURN_CORRECTION -> "RETURN_FIX";
            case END_NO_CHARGE -> "NO_CHARGE_END";
            case END_AND_INSPECT -> "END_AND_CHECK";
            case CLOSE_ONLY -> "NO_FIX";
        };
    }

    private static boolean isExplicitClientRejection(@Nullable Integer status, @Nullable String code) {
        if (status == null || code == null) {
            return false;
        }
        return (status == 400 && "RNT_INVALID_REQUEST".equals(code))
                || (status == 403 && "RNT_TENANT_MISMATCH".equals(code))
                || (status == 404 && "RNT_REPORT_NOT_FOUND".equals(code))
                || (status == 409 && "RNT_REQUEST_CONFLICT".equals(code));
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static String formatKst(Instant instant) {
        return instant.atOffset(KST).toString();
    }
}
