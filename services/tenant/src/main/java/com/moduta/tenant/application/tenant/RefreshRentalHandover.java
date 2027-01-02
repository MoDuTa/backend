package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.tenant.RentalHandoverCheck.*;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import com.moduta.tenant.domain.tenant.RentalHandoverChecks;
import com.moduta.tenant.domain.tenant.RentalHandoverChecks.Row;
import com.moduta.tenant.infra.client.RentalHandoverClient;
import com.moduta.tenant.infra.client.RentalHandoverResponse;
import java.time.*;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

/** F-TNT-12 정리 확인. 조회 전환 후 최초 확인, 승인·재승인 직전 재확인, 응답 종료 후 복구. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefreshRentalHandover {
    private final RentalHandoverChecks checks;
    private final RentalHandoverClient rental;
    private final DatabaseTime clock;
    private final TransactionTemplate transaction;

    public enum Purpose {
        GATEWAY_PREPARATION,
        BEFORE_APPROVAL,
        AFTER_RESPONSE
    }

    /** 별도 미배포 증빙이 유효하면 호출하지 않는다. 빈 결과는 선점 실패·종료 건 변경으로 보류한다. */
    public Optional<RentalHandoverCheck> execute(RentalHandoverCheck observed, Purpose purpose) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Rental 확인은 트랜잭션 밖에서 시작해야 합니다");
        var claim = transaction.execute(s -> claim(observed, purpose));
        if (claim.isEmpty()) return Optional.empty();
        var response = fetch(observed);
        var saved = transaction.execute(s -> finish(claim.get(), response));
        // 호출 실패는 fetch에서 이미 경고했다. 응답 검증 결과는 저장 시점에 달라질 수 있다.
        if (response.status() != Status.FAILED && saved.isPresent()) {
            var status = saved.get().status();
            if (status == Status.INVALID || status == Status.MISMATCH) {
                log.warn(
                        "API-RNT-55 reason={} tenantId={} endAppliedNo={}",
                        status,
                        observed.tenantId(),
                        observed.endAppliedNo());
            }
        }
        return saved;
    }

    private Optional<Row> claim(RentalHandoverCheck observed, Purpose purpose) {
        var current = checks.current(observed.tenantId(), observed.endAppliedNo(), true);
        if (current.isEmpty()) return Optional.empty();
        var row = current.get();
        var check = row.check();
        Instant now = clock.now();
        if (check.attemptNo() != observed.attemptNo()
                || (check.status() == Status.CHECKING
                        && (row.startedAt() == null
                                || now.isBefore(row.startedAt().plusSeconds(3))))
                || (purpose == Purpose.AFTER_RESPONSE && check.freshAt(now))) return Optional.empty();
        return checks.claim(row, now) ? current : Optional.empty();
    }

    private RentalHandoverResponse fetch(RentalHandoverCheck observed) {
        try {
            var response = rental.current(observed.tenantId());
            if (response == null || response.data() == null) return new RentalHandoverResponse(Status.INVALID, null);
            return RentalHandoverResponse.parse(observed.tenantId(), observed.endAppliedNo(), response.data());
        } catch (RemoteCallException ex) {
            if (ex.isNoResponse()) {
                log.warn(
                        "API-RNT-55 reason=NO_RESPONSE tenantId={} endAppliedNo={}",
                        observed.tenantId(),
                        observed.endAppliedNo());
            } else {
                // 오류 코드도 상대가 보낸 문자열이므로 계약에 있는 값만 기록한다.
                String code = switch (ex.getCode()) {
                    case "RNT_INTERNAL_AUTH_REQUIRED",
                            "RNT_ACCESS_DENIED",
                            "RNT_INVALID_REQUEST",
                            "RNT_TEMPORARILY_UNAVAILABLE" -> ex.getCode();
                    case null, default -> "UNKNOWN";
                };
                log.warn(
                        "API-RNT-55 status={} code={} tenantId={} endAppliedNo={}",
                        ex.getStatus(),
                        code,
                        observed.tenantId(),
                        observed.endAppliedNo());
            }
        } catch (RestClientException | HttpMessageConversionException ex) {
            log.warn(
                    "API-RNT-55 reason=UNREADABLE_RESPONSE tenantId={} endAppliedNo={}",
                    observed.tenantId(),
                    observed.endAppliedNo());
        } catch (RuntimeException ex) {
            log.warn(
                    "API-RNT-55 reason=CLIENT_FAILURE tenantId={} endAppliedNo={}",
                    observed.tenantId(),
                    observed.endAppliedNo());
        }
        return new RentalHandoverResponse(Status.FAILED, null);
    }

    private Optional<RentalHandoverCheck> finish(Row claim, RentalHandoverResponse response) {
        var before = claim.check();
        var current = checks.current(before.tenantId(), before.endAppliedNo(), true);
        if (current.isEmpty()) return Optional.empty();
        var row = current.get();
        if (row.historyId() != claim.historyId()
                || row.check().attemptNo() != before.attemptNo() + 1
                || row.check().status() != Status.CHECKING) return Optional.empty();
        Instant now = clock.now();
        var v = response.verification();
        Status status = response.status();
        // 자정을 걸친 응답은 전날의 조회 가능 여부일 수 있다.
        if (row.startedAt() == null
                || now.isBefore(row.startedAt())
                || !sameDay(row.startedAt(), now)
                || (before.rentalCheckedAt() != null && now.isBefore(before.rentalCheckedAt()))
                || (v != null && (!v.consistentAt(now) || (row.last() != null && !v.follows(row.last()))))) {
            status = Status.INVALID;
            v = null;
        }
        if (!checks.finish(row, status, v, now)) return Optional.empty();
        return Optional.of(new RentalHandoverCheck(
                before.tenantId(),
                before.endAppliedNo(),
                row.check().attemptNo(),
                status,
                v == null ? before.rentalCheckedAt() : now,
                v));
    }
}
