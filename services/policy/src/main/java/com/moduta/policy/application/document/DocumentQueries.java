package com.moduta.policy.application.document;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantStatusCache;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

/** F-POL-01 공개 문서, F-POL-06 관리자 약관 조회 공통 조건 */
@Service
@RequiredArgsConstructor
class DocumentQueries {
    private final TenantClient tenant;
    private final TenantStatusCache cache;
    static final String VERSIONS = """
 WITH versions AS (SELECT d.*,s.tenant_name,c.version_id AS current_id,CASE
 WHEN d.cancelled_at IS NOT NULL THEN 'CANCELLED' WHEN c.version_id=d.version_id THEN 'ACTIVE'
 WHEN d.effective_at>statement_timestamp() THEN 'PLANNED' ELSE 'PAST' END AS state
 FROM document_version d LEFT JOIN current_document c ON c.tenant_id IS NOT DISTINCT FROM d.tenant_id
 LEFT JOIN tenant_snapshot s ON s.tenant_id=d.tenant_id)
 """;
    static final String FIELDS = """
 jsonb_build_object('versionId',version_id,'status',state,'isCurrent',state='ACTIVE','effectiveAt',effective_at,'summary',summary)
 """;
    static final String ADMIN = """
 ||jsonb_build_object('reservationId',reservation_id,'changeKind',change_kind,'registeredBy',registered_by,'changeNo',(SELECT latest_change_no FROM version_order o WHERE o.version_id=v.version_id),'cancelledAt',cancelled_at)
 """;
    static final String PUBLIC = "||jsonb_build_object('tenantId',tenant_id,'documentType',document_type)";
    static final String LOCAL = """
 ||jsonb_build_object('rule',CASE WHEN state<>'CANCELLED' THEN (SELECT jsonb_build_object(
 'chargeUnitMinutes',charge_unit_minutes,'unitFee',unit_fee,'graceMinutes',grace_minutes,'feeCap',fee_cap,
 'theftHours',theft_hours,'lossHours',loss_hours,'refundDays',refund_days,'refundType',refund_type)
 FROM operating_rule o WHERE o.version_id=v.version_id) END,
 'products',CASE WHEN state<>'CANCELLED' AND tenant_id IS NOT NULL THEN coalesce((SELECT jsonb_agg(jsonb_build_object(
 'productCode',product_code,'productName',product_name,'productType',product_type,'price',price,'rideMinutes',ride_minutes,
 'validityDays',validity_days,'saleStatus',sale_status) ORDER BY product_code) FROM pass_product p
 WHERE p.version_id=v.version_id AND sale_status='SELLING'),'[]'::jsonb) END,
 'tenantName',tenant_name,'currentVersionId',current_id,'cancelledAt',cancelled_at,
 'summary',CASE WHEN state<>'CANCELLED' THEN summary END,'body',CASE WHEN state<>'CANCELLED' THEN body END)
 """;

    void visible(String id) {
        var status = cache.read(id).orElseGet(() -> currentStatus(id));
        switch (status) {
            case ACTIVE, PAUSED, ENDED -> {}
            case REGISTERED, READY -> throw POL_DOCUMENT_NOT_PUBLIC.failure();
        }
    }

    private TenantStatus currentStatus(String id) {
        try {
            var response = tenant.status(id);
            var status = response == null ? null : response.data();
            if (status == null || !id.equals(status.tenantId()) || status.operationStatus() == null)
                throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            return TenantStatus.valueOf(status.operationStatus());
        } catch (IllegalArgumentException | RestClientException e) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        } catch (RemoteCallException e) {
            if (e.hasCode("TNT_TENANT_NOT_FOUND")) throw POL_DOCUMENT_NOT_PUBLIC.failure();
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
    }
}
