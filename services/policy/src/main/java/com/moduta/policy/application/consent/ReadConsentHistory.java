package com.moduta.policy.application.consent;

import static com.moduta.policy.application.operatingquery.OperatingQueries.time;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-03 내 가입 동의 이력 조회 */
@Service
@RequiredArgsConstructor
public class ReadConsentHistory {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    // 항목과 예약을 따로 묶어 여러 예약이 있어도 선택이 중복되지 않게 한다.
    // current_document와 예약의 기준 시각은 같은 SQL의 statement_timestamp()다.
    private static final String HISTORY = """
            WITH choices AS (
                SELECT r.signup_request_id, r.agreed_at, c.tenant_id, c.version_id,
                       jsonb_agg(jsonb_build_object('itemCode', c.item_code, 'isAgreed', c.is_agreed)
                                 ORDER BY c.item_code) AS items
                FROM consent_request r JOIN consent_choice c USING (signup_request_id)
                WHERE r.account_id = :account AND r.status = 'RECORDED'
                  AND NOT EXISTS (SELECT FROM withdrawal_cleanup WHERE block_key = member_guard_key(:account))
                GROUP BY r.signup_request_id, r.agreed_at, c.tenant_id, c.version_id
            ), tenant_state AS (
                SELECT tenant_id, tenant_name,
                       is_end_pending OR (ended_at IS NOT NULL AND reconciled_at IS NULL) AS checking
                FROM tenant_snapshot
            ), planned AS (
                SELECT d.tenant_id, jsonb_agg(jsonb_build_object('versionId', d.version_id, 'effectiveAt', %s)
                                              ORDER BY d.effective_at, d.change_no) AS versions
                FROM document_version d LEFT JOIN tenant_snapshot t ON t.tenant_id = d.tenant_id
                WHERE d.cancelled_at IS NULL AND d.effective_at > statement_timestamp()
                  AND (t.ended_at IS NULL OR d.effective_at < t.ended_at)
                GROUP BY d.tenant_id
            )
            SELECT jsonb_build_object('signupRequestId', c.signup_request_id, 'agreedAt', %s,
                       'documents', jsonb_agg(jsonb_build_object(
                           'documentType', a.document_type, 'tenantId', c.tenant_id, 'tenantName', t.tenant_name,
                           'agreedVersionId', c.version_id, 'items', c.items,
                           'versionCheckStatus', CASE WHEN t.checking THEN 'CHECKING' ELSE 'CONFIRMED' END,
                           'currentVersionId', CASE WHEN t.checking THEN NULL ELSE v.version_id END,
                           'plannedVersions', CASE WHEN t.checking THEN '[]'::jsonb ELSE coalesce(p.versions, '[]'::jsonb) END)
                           ORDER BY c.tenant_id NULLS FIRST, c.version_id))
            FROM choices c
            JOIN document_version a ON a.version_id = c.version_id AND a.tenant_id IS NOT DISTINCT FROM c.tenant_id
            LEFT JOIN tenant_state t ON t.tenant_id = c.tenant_id
            LEFT JOIN current_document v ON v.tenant_id IS NOT DISTINCT FROM c.tenant_id
            LEFT JOIN planned p ON p.tenant_id IS NOT DISTINCT FROM c.tenant_id
            GROUP BY c.signup_request_id, c.agreed_at
            ORDER BY c.agreed_at DESC, c.signup_request_id
            """.formatted(time("d.effective_at"), time("c.agreed_at"));

    @Transactional(readOnly = true)
    public List<JsonNode> execute(String accountId) {
        return jdbc.sql(HISTORY)
                .param("account", accountId)
                .query((row, n) -> json.readTree(row.getString(1)))
                .list();
    }
}
