package com.moduta.rental.regional.application.rent.evidence;

import com.moduta.rental.regional.application.ride.LateLock;
import com.moduta.rental.regional.domain.rental.StartedRental;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * 증거를 한 번 훑는 트랜잭션 하나에서 판정하는 쪽끼리 나누는 값.
 *
 * <p>자리를 다시 잡아야 하는 대여가 있으면 훑기를 커밋한 뒤 중앙 rental에 묻고 처음부터 다시 훑는다({@link EvidencePasses}). 이미 저장한 사건은 건너뛰므로 다시
 * 훑어도 결과가 같다.
 */
public final class EvidencePass {

    private final Supplier<OffsetDateTime> clock;
    private final Map<String, SlotReply> replies;
    private final Set<String> givenUp;

    private final List<SlotAsk> asks = new ArrayList<>();
    private final Set<String> waiting = new HashSet<>();
    private final Map<StartedRental, String> lateConfirmed = new HashMap<>();
    private final List<LateLock> lateLocks = new ArrayList<>();
    private @Nullable OffsetDateTime now;

    EvidencePass(Supplier<OffsetDateTime> clock, Map<String, SlotReply> replies, Set<String> givenUp) {
        this.clock = clock;
        this.replies = replies;
        this.givenUp = givenUp;
    }

    /** 이번 훑기의 DB 시각. 처음 부를 때 읽으므로 행을 잠근 뒤에 부른다. */
    public OffsetDateTime now() {
        if (now == null) {
            now = clock.get();
        }
        return now;
    }

    /** 이 대여의 확정을 미뤘는지. 미뤘으면 뒤 사건도 저장하지 않는다(D-RNT-191). */
    public boolean isDeferred(String rentalId) {
        return waiting.contains(rentalId) || givenUp.contains(rentalId);
    }

    /** 확정을 미룬 대여가 하나라도 있는지 */
    public boolean hasDeferred() {
        return !waiting.isEmpty() || !givenUp.isEmpty();
    }

    /** 자리의 답을 받아야 해서 다시 훑는지. 다시 훑기 전에는 자전거의 마지막 값처럼 판정 뒤에 볼 것을 바꾸지 않는다. */
    public boolean willRunAgain() {
        return !asks.isEmpty();
    }

    void ask(SlotAsk ask) {
        asks.add(ask);
        waiting.add(ask.rentRequestId());
    }

    /** 이 요청을 처리하는 동안에는 다시 묻지 않는다. 증거가 다시 오면 처음부터 본다. */
    void giveUp(String rentRequestId) {
        givenUp.add(rentRequestId);
    }

    @Nullable
    SlotReply reply(String rentRequestId) {
        return replies.get(rentRequestId);
    }

    /** 관리자 반납 보정으로 끝난 대여의 잠금. 이번 훑기의 사건과 해제 기록을 모두 판정한 뒤에 마저 본다. */
    public void addLateLock(LateLock lock) {
        lateLocks.add(lock);
    }

    void addLateConfirmed(StartedRental rental, String userId) {
        lateConfirmed.put(rental, userId);
    }

    List<SlotAsk> asks() {
        return List.copyOf(asks);
    }

    List<LateLock> lateLocks() {
        return List.copyOf(lateLocks);
    }

    /** 이번 훑기에서 뒤늦게 확정한 대여와 그 이용자 */
    Map<StartedRental, String> lateConfirmed() {
        return Map.copyOf(lateConfirmed);
    }
}
