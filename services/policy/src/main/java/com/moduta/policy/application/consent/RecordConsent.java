package com.moduta.policy.application.consent;

import static com.moduta.policy.domain.PolicyError.*;

import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-09 가입 필수 동의 기록. 신청 번호를 잠그고 제시 당시의 항목 집합 전체를 검증한다. */
@Service
@RequiredArgsConstructor
public class RecordConsent {
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    public record Choice(String versionId, String itemCode, Boolean isAgreed) {}

    public record Command(
            String flowType,
            String flowId,
            String presentationId,
            String signupRequestId,
            String accountId,
            List<Choice> choices) {}

    public record Result(String signupRequestId, String accountId, String status, Instant agreedAt) {}

    record Key(String versionId, String itemCode) {}

    public Result execute(Command c) {
        try {
            return tx.execute(status -> record(c));
        } catch (DataAccessException | TransactionException e) {
            throw POL_CONSENT_UNCONFIRMED.failure();
        }
    }

    private Result record(Command c) {
        new PresentConsent.Flow(c.flowType(), c.flowId()).validate();
        for (String id : Arrays.asList(c.presentationId(), c.signupRequestId(), c.accountId()))
            if (id == null || id.isBlank() || id.length() > 40) throw POL_INVALID_INPUT.failure();
        if (c.choices() == null) throw POL_INVALID_INPUT.failure();
        Map<Key, Boolean> choices = new HashMap<>();
        for (var x : c.choices()) {
            if (x == null || x.versionId() == null || x.itemCode() == null || x.isAgreed() == null)
                throw POL_INVALID_INPUT.failure();
            if (choices.put(new Key(x.versionId(), x.itemCode()), x.isAgreed()) != null)
                throw POL_PRESENTATION_MISMATCH.failure();
        }
        var sorted = c.choices().stream()
                .sorted(Comparator.comparing(Choice::versionId).thenComparing(Choice::itemCode))
                .toList();
        var digest = jdbc.sql("SELECT encode(sha256(convert_to(?,'UTF8')),'hex')")
                .param(json.writeValueAsString(
                        List.of(c.accountId(), c.flowType(), c.flowId(), c.presentationId(), sorted)))
                .query(String.class)
                .single();
        ConsentLocks.lock(jdbc, c.accountId(), c.signupRequestId());
        if (jdbc.sql("SELECT EXISTS(SELECT FROM withdrawal_cleanup WHERE block_key=member_guard_key(?))")
                .param(c.accountId())
                .query(Boolean.class)
                .single()) throw POL_MEMBER_WITHDRAWN.failure();
        var saved = jdbc.sql("SELECT * FROM consent_request WHERE signup_request_id=? FOR UPDATE")
                .param(c.signupRequestId())
                .query((r, n) -> {
                    if (!c.accountId().equals(r.getString("account_id"))) throw POL_CONSENT_INPUT_CONFLICT.failure();
                    if ("CLEARED".equals(r.getString("status"))) throw POL_CONSENT_CLEARED.failure();
                    if (!digest.equals(r.getString("input_hash"))) throw POL_CONSENT_INPUT_CONFLICT.failure();
                    return new Result(
                            c.signupRequestId(),
                            c.accountId(),
                            "RECORDED",
                            r.getTimestamp("agreed_at").toInstant());
                })
                .optional();
        if (saved.isPresent()) return saved.get();
        var end = jdbc.sql(
                        "SELECT expires_at FROM presentation WHERE presentation_id=? AND flow_id=? AND flow_type=? FOR UPDATE")
                .params(c.presentationId(), c.flowId(), c.flowType())
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .optional()
                .orElseThrow(POL_PRESENTATION_MISMATCH::failure);
        var now = jdbc.sql("SELECT clock_timestamp()")
                .query((r, n) -> r.getTimestamp(1).toInstant())
                .single();
        if (!now.isBefore(end)) throw POL_PRESENTATION_EXPIRED.failure();
        if (jdbc.sql("SELECT EXISTS(SELECT FROM consent_request WHERE presentation_id=?)")
                .param(c.presentationId())
                .query(Boolean.class)
                .single()) throw POL_PRESENTATION_MISMATCH.failure();
        var expected = jdbc.sql(
                        "SELECT version_id,item_code,is_required FROM presentation_item WHERE presentation_id=? FOR SHARE")
                .param(c.presentationId())
                .query((r, n) -> Map.entry(new Key(r.getString(1), r.getString(2)), r.getBoolean(3)))
                .list();
        if (expected.isEmpty()
                || expected.size() != choices.size()
                || expected.stream().anyMatch(k -> !choices.containsKey(k.getKey())))
            throw POL_PRESENTATION_MISMATCH.failure();
        if (expected.stream().anyMatch(k -> k.getValue() && !Boolean.TRUE.equals(choices.get(k.getKey()))))
            throw POL_REQUIRED_NOT_AGREED.failure();
        jdbc.sql(
                        "INSERT INTO consent_request(signup_request_id,account_id,presentation_id,input_hash,status,agreed_at) VALUES (?,?,?,?,'RECORDED',?)")
                .params(c.signupRequestId(), c.accountId(), c.presentationId(), digest, java.sql.Timestamp.from(now))
                .update();
        try {
            for (var x : sorted)
                jdbc.sql(
                                "INSERT INTO consent_choice(signup_request_id,version_id,tenant_id,item_code,is_agreed) SELECT ?,version_id,tenant_id,item_code,? FROM presentation_item WHERE presentation_id=? AND version_id=? AND item_code=?")
                        .params(c.signupRequestId(), x.isAgreed(), c.presentationId(), x.versionId(), x.itemCode())
                        .update();
        } catch (DataIntegrityViolationException e) {
            // 요청은 방금 생성했고 제시 항목을 잠가 필수 동의까지 확인했다. trg_choice에서 달라질 수 있는 조건은 만료뿐이다.
            if (e.getMostSpecificCause() instanceof SQLException sql
                    && "23514".equals(sql.getSQLState())
                    && String.valueOf(sql.getMessage()).contains("invalid selection"))
                throw POL_PRESENTATION_EXPIRED.failure();
            throw e;
        }
        return new Result(c.signupRequestId(), c.accountId(), "RECORDED", now);
    }
}
