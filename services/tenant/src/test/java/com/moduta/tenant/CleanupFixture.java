package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.tenant.application.port.CleanupPort;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-12 정리 확인. 외부 연결 없이 제공자별 data를 합성한다. */
class CleanupFixture implements CleanupPort {
    volatile boolean invalidProof;
    private final JsonMapper json = JsonMapper.builder().build();
    final List<String> calls = new CopyOnWriteArrayList<>();
    volatile UnaryOperator<String> change = source -> source;

    private JsonNode data(String name, String source) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                .isFalse();
        calls.add(name);
        return json.readTree(change.apply(source));
    }

    private String status(End end) {
        return """
            {"tenantId":"%s","appliedNo":%d,"isEndReflected":true,
            """.formatted(end.tenantId(), end.endAppliedNo());
    }

    @Override
    public JsonNode remainingRentals(End end) {
        return data("rental", status(end) + """
            "remainingCount":0,"countedAt":"2025-12-19T02:00:00+09:00"}
            """);
    }

    @Override
    public JsonNode fieldOperations(End end) {
        return data("field", status(end) + """
            "remainingTotal":0,"activeSessionCount":0,"openVisitCount":0,"pendingScanCount":0,
            "pendingHandoverBikeCount":0,"isCleanupReady":true,"cleanupDoneAt":null,"checkedAt":"2025-12-19T02:00:00+09:00"}
            """);
    }

    @Override
    public JsonNode reports(End end) {
        return data("report", status(end) + """
            "openReportCount":0,"pendingIntakeCount":0}
            """);
    }

    private static final String CUTOFF = """
        "scopeStatus":"COMPLETED","closingDate":"2025-12-19","lastDoneDate":"2025-12-19",
        "pendingCount":0,"closedAt":"2025-12-20T03:40:00+09:00"
        """;

    @Override
    public JsonNode mileage(String tenantId) {
        return data(
                "mileage",
                "{\"tenantId\":\"" + tenantId + "\",\"isCompleted\":true,\"noResponseDays\":0," + CUTOFF + "}");
    }

    @Override
    public JsonNode statistics(String tenantId) {
        return data(
                "statistics",
                "{\"tenantId\":\"" + tenantId + "\",\"isAllCompleted\":true,\"sources\":[{\"sourceService\":\"RENTAL\","
                        + CUTOFF + "}]}");
    }

    @Override
    public Proof handover(End end) {
        calls.add("handover");
        return new Proof(invalidProof ? new End(end.tenantId(), 4) : end, true, change.apply("transfer-1"));
    }

    @Override
    public Proof preservation(End end) {
        calls.add("preservation");
        return new Proof(end, !invalidProof, change.apply("preserve-1"));
    }

    private static final String SCOPE = """
        "legacyOrgId":"org","migrationRef":"migration",
        """;
    private static final String HANDOVER = """
        "totalCount":"1","guidance":{"listVersion":1,"totalCount":"0","isVerified":true},
        "items":[{"accountRequestId":"synthetic-account","handoverRef":"receipt",
        "receivedAt":"2025-12-19T02:00:00+09:00",
        """;

    private String header(End end) {
        return """
            {"tenantId":"%s","endAppliedNo":%d,"scopes":[{
            """.formatted(end.tenantId(), end.endAppliedNo()) + SCOPE + HANDOVER;
    }

    @Override
    public JsonNode account(End end) {
        return data("account", header(end) + """
            "isTakenOver":true,"storedResult":"WAITING"}]}]}
            """);
    }

    @Override
    public JsonNode integration(End end) {
        return data(
                "integration",
                header(end) + """
            "lookupVerifiedAt":"2025-12-19T02:01:00+09:00"}],"tenantEndedUnsentCount":"2"}],"pendingLists":[
            """
                        + String.join(
                                ",",
                                pending("BILLING_SUCCESSION", "01955555-1234-7000-8000-123456789abc"),
                                pending("MILEAGE_MIGRATION", "initial"),
                                pending("MILEAGE_ADJUSTMENT", "adjust"),
                                pending("RENTAL_HISTORY", "ride"),
                                pending("PAYMENT_HISTORY", "pay"))
                        + "]}");
    }

    static String pending(String operation, String... ids) {
        return "{" + SCOPE + "\"operation\":\"" + operation + "\",\"listVersion\":1,\"totalCount\":\"" + ids.length
                + "\",\"requestIds\":" + JsonMapper.builder().build().writeValueAsString(ids) + "}";
    }

    @Override
    public JsonNode successionResults(String tenantId, List<String> ids) {
        return data("billing", """
            [{"successionRequestId":"%s","outcome":"NOT_FOUND"}]
            """.formatted(ids.getFirst()));
    }

    @Override
    public JsonNode mileageResults(String tenantId, String type, List<String> ids) {
        return data(type, """
            {"requestType":"%s","results":[{"requestId":"%s","result":"%s"}]}
            """.formatted(type, ids.getFirst(), type.equals("MIGRATION") ? "STORED" : "APPLIED"));
    }

    @Override
    public JsonNode rentalResults(String tenantId, List<String> ids) {
        return data("rides", """
            {"items":[{"reflectRequestId":"ride","outcome":"SAVED","saved":{"detail":"synthetic-detail"}}]}
            """);
    }

    @Override
    public JsonNode paymentResults(String tenantId, List<String> ids) {
        assertThat(tenantId).isEqualTo("001");
        assertThat(ids).hasSizeBetween(1, 100);
        return data(
                "payments",
                json.writeValueAsString(java.util.Map.of(
                        "items",
                        ids.stream()
                                .map(id -> java.util.Map.of("reflectRequestId", id, "outcome", "NONE"))
                                .toList())));
    }
}
