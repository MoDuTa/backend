package com.moduta.policy.application.operatingquery;

/** F-POL-01·06·07·14 정책 버전 조회. 공개 문서 v와 관리자·사본용 정책 d에서 같은 조건을 읽는다. */
public final class OperatingQueries {
    private OperatingQueries() {}

    public static final String RULE_SQL = rule("d");
    public static final String PRODUCTS_SQL = products("d", false);
    public static final String PUBLIC_RULE_SQL = rule("v");
    public static final String SELLING_SQL = products("v", true);

    private static String rule(String document) {
        return """
            (SELECT jsonb_build_object(
                'chargeUnitMinutes',o.charge_unit_minutes,'unitFee',o.unit_fee,'graceMinutes',o.grace_minutes,
                'feeCap',o.fee_cap,'theftHours',o.theft_hours,'lossHours',o.loss_hours,
                'monthlyOperatingHours',o.monthly_operating_hours,
                'refundDays',o.refund_days,'refundType',o.refund_type)
             FROM operating_rule o WHERE o.tenant_id=%1$s.tenant_id AND o.version_id=%1$s.version_id)
            """.formatted(document);
    }

    private static String products(String document, boolean onlySelling) {
        return """
                coalesce((SELECT jsonb_agg(jsonb_build_object(
                    'productCode',p.product_code,'productName',p.product_name,'productType',p.product_type,
                    'price',p.price,'rideMinutes',p.ride_minutes,'validityDays',p.validity_days,
                    'saleStatus',p.sale_status) ORDER BY p.product_code)
                 FROM pass_product p WHERE p.tenant_id=%1$s.tenant_id AND p.version_id=%1$s.version_id %2$s),'[]'::jsonb)
                """.formatted(document, onlySelling ? "AND p.sale_status='SELLING'" : "");
    }

    // PostgreSQL 세션의 시간대에 관계없이 한국 시각으로 보낸다.
    public static String time(String expression) {
        return "to_char(" + expression + " AT TIME ZONE 'Asia/Seoul','YYYY-MM-DD\"T\"HH24:MI:SS.US\"+09:00\"')";
    }

    public static final String VERSIONS = """
            WITH versions AS (
              SELECT v.*, t.tenant_name, c.version_id AS current_id,
                t.is_end_pending OR (t.ended_at IS NOT NULL AND t.reconciled_at IS NULL) AS closure_pending,
                CASE
                WHEN v.cancelled_at IS NOT NULL THEN 'CANCELLED'
                WHEN c.version_id=v.version_id THEN 'ACTIVE'
                WHEN v.effective_at>statement_timestamp() THEN 'PLANNED'
                ELSE 'PAST' END AS state
              FROM document_version v LEFT JOIN tenant_snapshot t ON t.tenant_id=v.tenant_id
              LEFT JOIN current_document c ON c.tenant_id IS NOT DISTINCT FROM v.tenant_id)
            """;

    static final String ADMIN = """
            jsonb_build_object('versionId',d.version_id,'tenantId',d.tenant_id,'reservationId',d.reservation_id,
                'status',d.state,'isCurrent',d.state='ACTIVE','changeKind',d.change_kind,
                'effectiveAt',%s,'summary',d.summary,'registeredBy',d.registered_by,
                'changeNo',o.latest_change_no,'cancelledAt',%s)
            """.formatted(time("d.effective_at"), time("d.cancelled_at"));
}
