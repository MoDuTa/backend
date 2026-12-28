package com.moduta.policy.application.document;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.policy.application.operating.ReconcileTenant;
import com.moduta.policy.application.operatingquery.OperatingQueries;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-POL-01 공개 문서, F-POL-06 관리자 약관 조회 공통 조건 */
@Service
@RequiredArgsConstructor
class DocumentQueries {
    private final ReconcileTenant reconcile;
    static final String VERSIONS = OperatingQueries.VERSIONS;
    static final String FIELDS = """
 jsonb_build_object('versionId',version_id,'status',state,'isCurrent',state='ACTIVE','effectiveAt',effective_at,'summary',summary)
 """;
    static final String ADMIN = """
 ||jsonb_build_object('reservationId',reservation_id,'changeKind',change_kind,'registeredBy',registered_by,'changeNo',(SELECT latest_change_no FROM version_order o WHERE o.version_id=v.version_id),'cancelledAt',cancelled_at)
 """;
    static final String PUBLIC = "||jsonb_build_object('tenantId',tenant_id,'documentType',document_type)";
    static final String LOCAL = """
 ||jsonb_build_object('rule',CASE WHEN state<>'CANCELLED' THEN %s END,
 'products',CASE WHEN state<>'CANCELLED' AND tenant_id IS NOT NULL THEN %s END,
 'tenantName',tenant_name,'currentVersionId',current_id,'cancelledAt',cancelled_at,
 'summary',CASE WHEN state<>'CANCELLED' THEN summary END,'body',CASE WHEN state<>'CANCELLED' THEN body END)
 """.formatted(OperatingQueries.PUBLIC_RULE_SQL, OperatingQueries.SELLING_SQL);

    void visible(String id) {
        var status = reconcile.execute(id, ReconcileTenant.Trigger.PUBLIC);
        switch (status) {
            case ACTIVE, PAUSED, ENDED -> {}
            case REGISTERED, READY -> throw POL_DOCUMENT_NOT_PUBLIC.failure();
        }
    }
}
