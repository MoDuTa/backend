package com.moduta.policy.application.operatingquery;

import static com.moduta.policy.application.operatingquery.OperatingQueries.SELLING_SQL;
import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.policy.infra.client.TenantClient;
import com.moduta.policy.infra.client.TenantStatusCache;
import com.moduta.policy.infra.client.TenantStatusCache.SaleStatus;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-02 판매 중 이용권 확인 */
@Service
@RequiredArgsConstructor
public class ListSellingPassProducts {
    private final TenantStatusCache cache;
    private final TenantClient tenant;
    private final JdbcClient jdbc;
    private final JsonMapper json;

    // 현재 버전이 없어도 지자체의 판정값과 빈 목록을 반환한다.
    private static final String LIST = """
            SELECT jsonb_build_object(
                'tenantId',t.tenant_id,'tenantStatus',t.status,'isPurchasable',t.allowed,
                'versionId',v.version_id,'refundDays',r.refund_days,'refundType',r.refund_type,
                'products',CASE WHEN t.allowed THEN %s ELSE '[]'::jsonb END)
            FROM (VALUES (:id, :status, :allowed)) AS t(tenant_id,status,allowed)
            LEFT JOIN %s v ON v.tenant_id=t.tenant_id
            LEFT JOIN operating_rule r ON r.tenant_id=v.tenant_id AND r.version_id=v.version_id
            """;

    private static final String CURRENT = LIST.formatted(SELLING_SQL, "current_document");

    // 종료 통지가 늦어도 실제 종료 시각과 같거나 늦은 예약은 시행되지 않는다(R-POL-05).
    private static final String ENDED = LIST.formatted(SELLING_SQL, """
            (SELECT tenant_id,version_id FROM document_version
             WHERE tenant_id=:id AND cancelled_at IS NULL
               AND effective_at<=statement_timestamp() AND effective_at<:endedAt
             ORDER BY effective_at DESC,change_no DESC LIMIT 1)
            """);

    public JsonNode execute(String tenantId) {
        if (!tenantId.matches("(?!000)[0-9]{3}")) throw POL_INVALID_INPUT.failure();
        var sale = cache.readForSale(tenantId).orElseGet(() -> currentStatus(tenantId));
        var query = sale.endedAt() == null
                ? jdbc.sql(CURRENT)
                : jdbc.sql(ENDED).param("endedAt", sale.endedAt().atOffset(ZoneOffset.UTC));
        return query.param("id", tenantId)
                .param("status", sale.status().name())
                .param("allowed", sale.purchaseAllowed())
                .query((row, n) -> json.readTree(row.getString(1)))
                .single();
    }

    private SaleStatus currentStatus(String id) {
        try {
            var response = tenant.status(id);
            var source = response == null ? null : response.data();
            if (source == null
                    || !id.equals(source.tenantId())
                    || source.operationStatus() == null
                    || source.flags() == null
                    || source.appliedNo() == null
                    || source.appliedNo() < 1
                    || source.latestChangeNo() == null
                    || source.latestChangeNo() < source.appliedNo()
                    || source.latestChangeNo() > 9007199254740991L
                    || source.appliedAt() == null) throw POL_TENANT_STATUS_UNAVAILABLE.failure();

            var status = TenantStatus.valueOf(source.operationStatus());
            if (!TenantStatusCache.consistent(status, source.flags(), source.ending())
                    || (status == TenantStatus.ENDED) != (source.endedAt() != null)
                    || (status == TenantStatus.ENDED && source.reservation() != null))
                throw POL_TENANT_STATUS_UNAVAILABLE.failure();
            return new SaleStatus(
                    status, source.flags().path("isPurchaseAllowed").asBoolean(), source.endedAt());
        } catch (RemoteCallException e) {
            if (Integer.valueOf(404).equals(e.getStatus()) && e.hasCode("TNT_TENANT_NOT_FOUND"))
                throw POL_TENANT_NOT_FOUND.failure();
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        } catch (IllegalArgumentException | RestClientException e) {
            throw POL_TENANT_STATUS_UNAVAILABLE.failure();
        }
    }
}
