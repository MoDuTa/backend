package com.moduta.policy.application.consent;

import static com.moduta.policy.domain.PolicyError.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.policy.infra.client.TenantClient;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

/** F-POL-04 가입 제시 목록 발급 */
@Service
@RequiredArgsConstructor
public class PresentConsent {
    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final TenantClient tenant;
    private final TransactionTemplate tx;

    public record Flow(String flowType, String flowId) {
        void validate() {
            if (!("PHONE".equals(flowType) || "FIRST_LOGIN".equals(flowType))
                    || flowId == null
                    || flowId.isBlank()
                    || flowId.length() > 40) throw POL_INVALID_INPUT.failure();
        }
    }

    public record Item(String itemCode, boolean isRequired) {}

    public record Document(
            String versionId,
            String documentType,
            @Nullable String tenantId,
            @Nullable String tenantName,
            Instant effectiveAt,
            String documentPath,
            List<Item> items) {}

    public record Result(String presentationId, Instant presentedAt, Instant expiresAt, List<Document> documents) {}

    public Result execute(Flow request) {
        request.validate();
        TenantClient.Selection selection;
        try {
            var response = tenant.active();
            selection = response == null ? null : response.data();
        } catch (RemoteCallException | RestClientException e) {
            throw POL_PRESENTATION_UNAVAILABLE.failure();
        }
        if (selection == null
                || selection.tenants() == null
                || selection.tenants().size() != selection.totalCount()
                || selection.checkedAt() == null) throw POL_PRESENTATION_UNAVAILABLE.failure();
        var active = new LinkedHashMap<String, String>();
        for (var item : selection.tenants())
            if (item == null
                    || item.tenantId() == null
                    || !item.tenantId().matches("(?!000)[0-9]{3}")
                    || item.tenantName() == null
                    || item.tenantName().isBlank()
                    || active.put(item.tenantId(), item.tenantName()) != null)
                throw POL_PRESENTATION_UNAVAILABLE.failure();
        try {
            return tx.execute(s -> save(request, active));
        } catch (DataAccessException | TransactionException e) {
            throw POL_PRESENTATION_UNAVAILABLE.failure();
        }
    }

    private Result save(Flow request, Map<String, String> active) {
        var docs = jdbc
                .sql(
                        "SELECT version_id,document_type,tenant_id,effective_at FROM current_document ORDER BY tenant_id NULLS FIRST")
                .query((r, n) -> {
                    var id = r.getString(1);
                    var code = r.getString(3);
                    return new Document(
                            id,
                            r.getString(2),
                            code,
                            code == null ? null : active.get(code),
                            r.getTimestamp(4).toInstant(),
                            "/policy/documents/" + id,
                            List.of(new Item(code == null ? "TERMS_OF_SERVICE" : "LOCAL_POLICY", true)));
                })
                .list()
                .stream()
                .filter(d -> d.tenantId() == null || d.tenantName() != null)
                .toList();
        if (docs.size() != active.size() + 1) throw POL_PRESENTATION_UNAVAILABLE.failure();
        String id = numbers.next();
        var now = jdbc.sql("SELECT clock_timestamp()")
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .single();
        var end = now.plusSeconds(1800);
        jdbc.sql(
                        "INSERT INTO presentation(presentation_id,flow_type,flow_id,presented_at,expires_at) VALUES (?,?,?,?,?)")
                .params(
                        id,
                        request.flowType(),
                        request.flowId(),
                        java.sql.Timestamp.from(now),
                        java.sql.Timestamp.from(end))
                .update();
        for (var d : docs)
            jdbc.sql(
                            "INSERT INTO presentation_item(presentation_id,version_id,tenant_id,item_code,is_required) SELECT ?,version_id,tenant_id,?,true FROM document_version WHERE version_id=?")
                    .params(id, d.items().getFirst().itemCode(), d.versionId())
                    .update();
        return new Result(id, now, end, docs);
    }
}
