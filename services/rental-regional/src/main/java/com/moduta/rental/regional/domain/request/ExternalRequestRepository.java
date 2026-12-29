package com.moduta.rental.regional.domain.request;

import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 번호를 붙여 온 요청의 처리 결과(ERD 3.21). */
@Repository
@RequiredArgsConstructor
public class ExternalRequestRepository {

    private final JdbcClient jdbc;

    public Optional<StoredResult> find(ExternalRequestType type, String requestId) {
        return jdbc.sql("""
                SELECT content_hash, result FROM external_request
                WHERE request_type = :type AND request_id = :requestId
                """)
                .param("type", type.name())
                .param("requestId", requestId)
                .query((rs, row) -> new StoredResult(rs.getString("content_hash"), rs.getString("result")))
                .optional();
    }

    /**
     * 확정한 결과를 남긴다.
     *
     * @param resultCode 결과 코드. 거절이면 거절 사유다
     * @param result 돌려줄 결과(JSON)
     * @return 0이면 같은 번호의 다른 요청이 먼저 저장했다
     */
    public int insertIfAbsent(ExternalRequest request, String resultCode, String result, OffsetDateTime now) {
        return jdbc.sql("""
                INSERT INTO external_request
                    (request_type, request_id, bike_no, observed_at, content_hash, result_code, result, processed_at)
                VALUES (:type, :requestId, :bikeNo, :observedAt, :contentHash, :resultCode, CAST(:result AS jsonb), :now)
                ON CONFLICT (request_type, request_id) DO NOTHING
                """)
                .param("type", request.type().name())
                .param("requestId", request.requestId())
                .param("bikeNo", request.bikeNo())
                .param("observedAt", request.observedAt())
                .param("contentHash", request.contentHash())
                .param("resultCode", resultCode)
                .param("result", result)
                .param("now", now)
                .update();
    }
}
