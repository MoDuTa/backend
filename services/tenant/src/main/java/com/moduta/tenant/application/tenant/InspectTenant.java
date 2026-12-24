package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.user.UserRole;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-08 지자체 목록·상세(관리자) */
@Service
@RequiredArgsConstructor
public class InspectTenant {
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private static final String DETAIL = """
 SELECT t.*,j.checked_at,j.failure_reason,h.document_no,h.received_on,
 EXISTS(SELECT 1 FROM status_reservation r JOIN operation_history o USING(tenant_id,reservation_no)
 WHERE r.tenant_id=t.tenant_id AND r.status='RESERVED' AND r.target_status='PAUSED'
 AND o.operation_type IN ('SCHEDULE','REPLACE') AND o.actor_role='TENANT_MASTER') local_pause,
 (SELECT jsonb_build_object('requestId',request_id,'requestType',request_type,'submittedAt',submitted_at)
 FROM activation_request WHERE tenant_id=t.tenant_id AND status='PENDING') pending,
 (SELECT jsonb_build_object('reservationNo',reservation_no,'targetStatus',target_status,'effectiveAt',effective_at,
 'status',status,'previousReservationNo',previous_reservation_no,'reason',reason,'requestedBy',requested_by,'closedChangeNo',closed_change_no)
 FROM status_reservation WHERE tenant_id=t.tenant_id AND status='RESERVED') reservation,
 EXISTS(SELECT FROM status_history WHERE tenant_id=t.tenant_id AND operation_status='ACTIVE') activated
 FROM tenant t LEFT JOIN operation_history h ON t.tenant_id=h.tenant_id AND h.operation_type='REGISTER'
 LEFT JOIN infrastructure_job j ON j.job_id=t.current_deployment_job_id AND t.tenant_id=j.tenant_id WHERE t.tenant_id=?
 """;
    private final Clock clock;

    public Map<String, Object> execute(String id, UserRole role) {
        return jdbc.sql(DETAIL)
                .param(id)
                .query((rs, n) -> {
                    var result = new LinkedHashMap<String, Object>();
                    for (String key : List.of(
                            "tenantId",
                            "tenantName",
                            "officialCode",
                            "version",
                            "infoChangeNo",
                            "operationStatus",
                            "statusReason",
                            "statusActorRole",
                            "terminationType",
                            "endedAt",
                            "cleanupCompletedAt",
                            "deploymentStatus",
                            "masterIssuanceStatus")) {
                        var column = key.replaceAll("([A-Z])", "_$1").toLowerCase(Locale.ROOT);
                        result.put(
                                key,
                                key.endsWith("At") ? rs.getObject(column, OffsetDateTime.class) : rs.getObject(column));
                    }
                    result.put("appliedNo", rs.getLong("applied_status_change_no"));
                    result.put("latestChangeNo", rs.getLong("latest_status_change_no"));
                    result.put(
                            "mapBounds",
                            new TenantRegistration.Bounds(
                                    rs.getBigDecimal("south_latitude"),
                                    rs.getBigDecimal("west_longitude"),
                                    rs.getBigDecimal("north_latitude"),
                                    rs.getBigDecimal("east_longitude")));
                    result.put("registeredAt", rs.getObject("created_at", OffsetDateTime.class));
                    result.put(
                            "registrationDocument",
                            rs.getString("document_no") == null
                                    ? null
                                    : Map.of(
                                            "documentNo",
                                            rs.getString("document_no"),
                                            "receivedOn",
                                            rs.getDate("received_on").toLocalDate()));
                    result.put("deploymentJobId", rs.getString("current_deployment_job_id"));
                    result.put("deploymentCheckedAt", rs.getObject("checked_at", OffsetDateTime.class));
                    result.put("deploymentFailureReason", rs.getString("failure_reason"));
                    var status = rs.getString("operation_status");
                    var reserved = rs.getString("reservation");
                    var pending = rs.getString("pending");
                    result.put("pendingRequest", pending == null ? null : json.readTree(pending));
                    var reservation = reserved == null ? null : json.readTree(reserved);
                    String target = reservation == null
                            ? ""
                            : reservation.get("targetStatus").asString();
                    if (reservation instanceof tools.jackson.databind.node.ObjectNode obj)
                        obj.set("flags", json.valueToTree(flags(target, rs.getBoolean("activated"))));
                    result.put("reservation", reservation);
                    result.put(
                            "flags",
                            flags(
                                    status,
                                    rs.getBoolean("activated") && rs.getTimestamp("cleanup_completed_at") == null));
                    List<String> actions = new ArrayList<>();
                    boolean central = role == UserRole.CENTRAL_MASTER;
                    boolean beforeEffectiveAt = reservation != null
                            && OffsetDateTime.parse(
                                            reservation.get("effectiveAt").asString())
                                    .isAfter(OffsetDateTime.now(clock));
                    if (status.equals("ACTIVE") && (central || role == UserRole.TENANT_MASTER)) {
                        if (target.isEmpty()) actions.add("SCHEDULE_PAUSE");
                        else if (target.equals("PAUSED")
                                && beforeEffectiveAt
                                && (central || rs.getBoolean("local_pause")))
                            actions.addAll(List.of("REPLACE_PAUSE", "CANCEL_PAUSE"));
                    }
                    if (central && !status.equals("ENDED")) {
                        actions.add("EDIT_INFO");
                        if (status.equals("REGISTERED")
                                && rs.getString("deployment_status").equals("COMPLETED")) {
                            switch (rs.getString("master_issuance_status")) {
                                case "UNKNOWN" -> actions.add("RECHECK_MASTER_ISSUANCE");
                                case "NOT_ISSUED" -> actions.add("ISSUE_MASTER");
                                default -> {}
                            }
                        }
                        if (pending != null) actions.addAll(List.of("ACCEPT_REQUEST", "REJECT_REQUEST"));
                        if (reservation == null) actions.add("SCHEDULE_END");
                        else if (target.equals("ENDED") && beforeEffectiveAt)
                            actions.addAll(List.of("REPLACE_END", "CANCEL_END"));
                    }
                    if (role == UserRole.TENANT_MASTER && (status.equals("READY") || status.equals("PAUSED"))) {
                        if (pending != null) actions.add("CANCEL_REQUEST");
                        else if (target.isEmpty()) actions.addAll(List.of("PRECHECK", "SUBMIT_REQUEST"));
                    }
                    result.put("availableActions", actions);
                    return (Map<String, Object>) result;
                })
                .optional()
                .orElseThrow(TNT_TENANT_NOT_FOUND::failure);
    }

    private Map<String, Boolean> flags(String status, boolean recorded) {
        // 종료 예정 시각에 따른 등록 차단은 API-TNT-29의 내부 조회에만 적용한다.
        var v = GetTenantStatus.flags(status, recorded, false);
        return Map.of(
                "isSelectable",
                v.isSelectable(),
                "isMapVisible",
                v.isMapVisible(),
                "isPurchaseAllowed",
                v.isPurchaseAllowed(),
                "isRentalAllowed",
                v.isRentalAllowed(),
                "isPolicySaveAllowed",
                v.isPolicySaveAllowed(),
                "isAccountManageAllowed",
                v.isAccountManageAllowed(),
                "isAssetRegistrationAllowed",
                v.isAssetRegistrationAllowed());
    }
}
