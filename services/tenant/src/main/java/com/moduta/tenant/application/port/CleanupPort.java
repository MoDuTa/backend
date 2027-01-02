package com.moduta.tenant.application.port;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** F-TNT-12 정리 확인. 제공자 응답 중 data만 읽는다. 계약 협의 전에는 격리 시험에서만 구현한다. */
public interface CleanupPort {
    record End(String tenantId, long endAppliedNo) {}

    // API-RNT-43, API-FOP-36, API-RPT-15
    JsonNode remainingRentals(End end);

    JsonNode fieldOperations(End end);

    JsonNode reports(End end);

    // API-MIL-15, API-STT-03
    JsonNode mileage(String tenantId);

    JsonNode statistics(String tenantId);

    // 전체 인계·보존 확인 참조의 출처와 권한은 인프라와 협의한다.
    record Proof(End end, boolean verified, String reference) {}

    Proof handover(End end);

    Proof preservation(End end);

    // API-ITG-10, API-ACC-77
    JsonNode integration(End end);

    JsonNode account(End end);

    // 원 요청을 보내는 기능은 없다. API-BIL-25, API-MIL-14, API-RNT-45, API-PAY-16
    JsonNode successionResults(String tenantId, List<String> successionRequestIds);

    JsonNode mileageResults(String tenantId, String requestType, List<String> requestIds);

    JsonNode rentalResults(String tenantId, List<String> reflectRequestIds);

    JsonNode paymentResults(String tenantId, List<String> reflectRequestIds);
}
