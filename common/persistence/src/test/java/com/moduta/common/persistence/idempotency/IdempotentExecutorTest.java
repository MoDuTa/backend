package com.moduta.common.persistence.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.FixedErrorCode;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.core.idempotency.RequestActor;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@SpringBootTest(
        properties = {
            "moduta.service-name=station",
            "moduta.scope=REGION",
            "moduta.tenant-id=001",
            "moduta.idempotency.enabled=true"
        })
class IdempotentExecutorTest {

    private static final String API = "API-STN-07";

    @Autowired
    IdempotentExecutor idempotent;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    MovableClock clock;

    @Autowired
    PlatformTransactionManager transactionManager;

    record Body(String name, @Nullable String note) {}

    private static IdempotencyKey key(RequestActor actor, Map<String, String> pathVariables) {
        return IdempotencyKey.of("key-1", actor, TestNumbers.SEOUL, pathVariables);
    }

    private static IdempotencyKey key() {
        return key(RequestActor.user("u1"), Map.of());
    }

    /** 이름을 한 줄 넣고 몇 번째 줄인지 답하는 업무 */
    private Supplier<IdempotentResponse> save(String name) {
        return () -> {
            insert(name);
            return IdempotentResponse.confirmed(201, Map.of("name", name, "count", count("probe")));
        };
    }

    private void insert(String name) {
        jdbc.sql("INSERT INTO probe VALUES (?)").param(name).update();
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    @Test
    @DisplayName("규격 3.2 같은 키로 다시 오면 다시 처리하지 않고 처음 결과를 준다")
    void replaysConfirmedResult() {
        Body body = new Body("a", null);
        idempotent.execute(API, key(), body, save("a"));

        IdempotentResponse again = idempotent.execute(API, key(), body, save("a"));

        assertThat(count("probe")).isEqualTo(1);
        assertThat(again.status()).isEqualTo(201);
        assertThat(((JsonNode) again.body()).path("count").asInt()).isEqualTo(1);
        assertThat(idempotent.find(API, key(), body)).contains(again);
    }

    @Test
    @DisplayName("규격 10장 같은 키에 본문이나 경로 변수가 다르면 409로 거절하고 처음 결과는 그대로 둔다")
    void rejectsDifferentRequest() {
        Body body = new Body("a", null);
        idempotent.execute(API, key(), body, save("a"));

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> idempotent.execute(API, key(), new Body("b", null), save("b")))
                .satisfies(e -> assertThat(e.getErrorCode().name()).isEqualTo("STN_KEY_CONFLICT"));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> idempotent.execute(
                        API, key(RequestActor.user("u1"), Map.of("stationId", "9")), body, save("b")))
                .satisfies(e -> assertThat(e.getErrorCode().name()).isEqualTo("STN_KEY_CONFLICT"));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> idempotent.find(API, key(), new Body("b", null)))
                .satisfies(e -> assertThat(e.getErrorCode().name()).isEqualTo("STN_KEY_CONFLICT"));

        assertThat(idempotent.execute(API, key(), body, save("b")).status()).isEqualTo(201);
        assertThat(count("probe")).isEqualTo(1);
    }

    @Test
    @DisplayName("규격 10장 호출 주체나 API가 다르면 같은 키라도 다른 요청이다")
    void separatesActorAndApi() {
        Body body = new Body("a", null);
        idempotent.execute(API, key(), body, save("a"));
        idempotent.execute(API, key(RequestActor.user("u2"), Map.of()), body, save("b"));
        idempotent.execute(API, key(RequestActor.service(ServiceModule.TENANT.central()), Map.of()), body, save("c"));
        idempotent.execute("API-STN-11", key(), body, save("d"));

        assertThat(count("probe")).isEqualTo(4);
    }

    @Test
    @DisplayName("규격 3.2 최종 거절은 업무를 되돌린 뒤 고정하고, 그 밖의 거절은 다시 판정한다")
    void fixesOnlyFinalRejection() {
        Supplier<IdempotentResponse> temporary = rejecting(new FixedErrorCode("STN_BUSY", 409, "잠시 후", false));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> idempotent.execute(API, key(), null, temporary));
        assertThat(count("probe")).isZero();
        assertThat(count("idempotency_key")).isEqualTo(1);
        assertConflict("다른 본문");

        Supplier<IdempotentResponse> last = rejecting(new FixedErrorCode("STN_CLOSED", 409, "폐쇄", true));
        assertThatExceptionOfType(BusinessException.class).isThrownBy(() -> idempotent.execute(API, key(), null, last));
        assertThat(count("probe")).isZero();

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> idempotent.execute(API, key(), null, save("a")))
                .withMessage("폐쇄")
                .satisfies(e -> {
                    assertThat(e.getErrorCode().name()).isEqualTo("STN_CLOSED");
                    assertThat(e.getErrorCode().getStatus()).isEqualTo(409);
                });
        assertThat(count("probe")).isZero();
    }

    private Supplier<IdempotentResponse> rejecting(FixedErrorCode code) {
        return () -> {
            insert("되돌릴 줄");
            throw new BusinessException(code);
        };
    }

    @Test
    @DisplayName("규격 3.2 처리 중 같은 임시 결과는 키와 요청 해시만 남겨, 같은 요청은 다시 판정하고 다른 요청은 거절한다")
    void rejudgesTemporaryResult() {
        IdempotentResponse first =
                idempotent.execute(API, key(), null, () -> IdempotentResponse.temporary(202, "처리 중"));
        assertThat(jdbc.sql("SELECT count(*) FROM idempotency_key WHERE response_status IS NULL")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertConflict("다른 본문");
        assertThat(idempotent.find(API, key(), null)).isEmpty();
        IdempotentResponse second = idempotent.execute(API, key(), null, save("a"));

        assertThat(first.status()).isEqualTo(202);
        assertThat(second.status()).isEqualTo(201);
        assertThat(idempotent.execute(API, key(), null, save("b")).status()).isEqualTo(201);
        assertThat(count("probe")).isEqualTo(1);
    }

    private void assertConflict(Object otherRequest) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> idempotent.execute(API, key(), otherRequest, save("다른 요청")))
                .satisfies(e -> assertThat(e.getErrorCode().name()).isEqualTo("STN_KEY_CONFLICT"));
        assertThat(count("probe")).isZero();
    }

    @Test
    @DisplayName("규격 3.2 예상하지 못한 오류면 키도 함께 되돌려 다시 처리할 수 있다")
    void allowsRetryAfterFailure() {
        assertThatIllegalStateException()
                .isThrownBy(() -> idempotent.execute(API, key(), null, () -> {
                    insert("a");
                    throw new IllegalStateException();
                }));

        assertThat(idempotent.execute(API, key(), null, save("a")).status()).isEqualTo(201);
        assertThat(count("probe")).isEqualTo(1);
    }

    @Test
    @DisplayName("규격 10장 24시간이 지난 키는 새 요청으로 처리한다")
    void reusesExpiredKey() {
        idempotent.execute(API, key(), "처음", save("a"));

        clock.advance(Duration.ofHours(24));

        assertThat(idempotent.find(API, key(), "다음")).isEmpty();
        idempotent.execute(API, key(), "다음", save("b"));
        assertThat(count("probe")).isEqualTo(2);
        assertThat(count("idempotency_key")).isEqualTo(1);
    }

    @Test
    @DisplayName("규격 3.2 거절은 확정 결과로 담지 못하고 예외로만 고정한다")
    void refusesRejectionAsConfirmed() {
        assertThatIllegalArgumentException().isThrownBy(() -> IdempotentResponse.confirmed(409, Map.of("data", "x")));
        assertThat(IdempotentResponse.temporary(409, null).isConfirmed()).isFalse();
    }

    @Test
    @DisplayName("본문이 없는 확정 결과도 그대로 돌려준다")
    void replaysEmptyBody() {
        idempotent.execute(API, key(), null, () -> IdempotentResponse.confirmed(204, null));

        IdempotentResponse again = idempotent.execute(API, key(), null, save("a"));

        assertThat(again).isEqualTo(IdempotentResponse.confirmed(204, null));
    }

    @Test
    @DisplayName("규격 3.2 같은 키가 동시에 와도 한 번만 처리하고 둘 다 같은 결과를 받는다")
    void processesOnceWhenConcurrent() {
        for (int round = 0; round < 20; round++) {
            IdempotencyKey key =
                    IdempotencyKey.of("round-" + round, RequestActor.user("u1"), TestNumbers.SEOUL, Map.of());
            String name = "n" + round;

            List<Outcome<IdempotentResponse>> outcomes =
                    ConcurrentCalls.twice(() -> idempotent.execute(API, key, name, () -> slowly(save(name))));

            assertThat(outcomes).allSatisfy(outcome -> {
                assertThat(outcome.error()).isNull();
                assertThat(outcome.value().status()).isEqualTo(201);
            });
            // 처음 응답은 객체이고 다시 준 응답은 JSON 트리라 같은 모양으로 바꿔 비교한다
            assertThat(outcomes)
                    .extracting(outcome ->
                            json.<JsonNode>valueToTree(outcome.value().body()))
                    .containsOnly(json.valueToTree(Map.of("name", name, "count", round + 1)));
            assertThat(count("probe")).isEqualTo(round + 1);
        }
    }

    @Test
    @DisplayName("규격 3.2 동시에 온 둘 중 먼저 온 쪽이 실패하면 기다리던 쪽이 이어서 처리한다")
    void waiterTakesOverWhenFirstFails() {
        AtomicInteger calls = new AtomicInteger();

        List<Outcome<IdempotentResponse>> outcomes =
                ConcurrentCalls.twice(() -> idempotent.execute(API, key(), null, () -> {
                    if (calls.incrementAndGet() == 1) {
                        slowly(save("되돌릴 줄"));
                        throw new IllegalStateException("먼저 온 쪽의 실패");
                    }
                    return save("a").get();
                }));

        assertThat(outcomes).filteredOn(o -> o.error() != null).hasSize(1);
        assertThat(outcomes).filteredOn(o -> o.value() != null).hasSize(1);
        assertThat(count("probe")).isEqualTo(1);
    }

    @Test
    @DisplayName("이미 열린 트랜잭션 안에서는 시작하지 않는다")
    void refusesInsideTransaction() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new TransactionTemplate(transactionManager)
                        .executeWithoutResult(status -> idempotent.execute(API, key(), null, save("a"))));
    }

    private static IdempotentResponse slowly(Supplier<IdempotentResponse> action) {
        IdempotentResponse response = action.get();
        try {
            // 늦게 온 쪽이 키에서 기다리게 만든다
            Thread.sleep(30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return response;
    }
}
