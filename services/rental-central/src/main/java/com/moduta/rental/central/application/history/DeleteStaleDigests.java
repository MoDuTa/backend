package com.moduta.rental.central.application.history;

import com.moduta.rental.central.domain.handover.HandoverDigestRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-RNT-34 중앙 이용 내역 반영(철거 전 3단계, 남은 묶음 삭제). 대조를 확정하지 않고 멈춘 검증의 묶음을 지운다.
 *
 * <p>오래 잠그지 않게 나눠 지우고 나눈 것마다 커밋한다. 그래서 트랜잭션으로 묶지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeleteStaleDigests {

    /** 받은 뒤 두는 기간(안) */
    private static final Duration KEEP = Duration.ofDays(1);

    private static final int CHUNK = 5000;

    private final HandoverDigestRepository digests;
    private final Clock clock;

    public void execute() {
        OffsetDateTime receivedBefore = clock.instant().minus(KEEP).atOffset(ZoneOffset.UTC);
        long total = 0;
        int deleted;
        do {
            deleted = digests.deleteReceivedBefore(receivedBefore, CHUNK);
            total += deleted;
        } while (deleted == CHUNK);
        if (total > 0) {
            log.info("인수 검증에서 남은 묶음을 지웠습니다: {}건", total);
        }
    }
}
