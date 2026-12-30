package com.moduta.payment.application.check;

import com.moduta.payment.application.DatabaseNow;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.function.Consumer;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** F-PAY-07의 주기 작업이 한 회차를 도는 방법(D-PAY-13·25). */
@Component
@RequiredArgsConstructor
public class CheckRounds {

    /** 한 번에 고르는 건수 */
    public static final int LIMIT = 100;

    /** 이 시간이 지나면 새 건을 시작하지 않는다. 마지막 건이 20초 걸려도 잠금 54초 안에 끝난다. */
    private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

    private final DatabaseNow now;

    public Round start() {
        OffsetDateTime startedAt = now.get();
        return new Round(now, startedAt, startedAt.plus(TIME_LIMIT));
    }

    /** 한 회차. 종류가 다른 건을 이어서 돌려도 시간은 함께 쓴다. */
    @Slf4j
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Round {

        private final DatabaseNow now;
        private final OffsetDateTime startedAt;
        private final OffsetDateTime endsAt;

        public OffsetDateTime startedAt() {
            return startedAt;
        }

        /** 이 회차에 쓸 시간이 지났는지. 지났으면 새 건을 시작하지 않는다. */
        public boolean isOver() {
            return !now.get().isBefore(endsAt);
        }

        /**
         * 한 건씩 처리한다. 한 건에서 예외가 나도 나머지를 계속하고, 시간이 다 되면 남은 건을 다음 회차로 넘긴다.
         *
         * @param onError 예외가 난 건을 뒤로 미루거나 빼는 일. 같은 건이 앞자리를 차지해 나머지를 막지 않게 한다
         * @return 예외 없이 모두 처리했으면 true
         */
        public <T> boolean run(List<T> due, Consumer<T> work, Consumer<T> onError) {
            boolean allDone = true;
            for (int done = 0; done < due.size(); done++) {
                if (isOver()) {
                    log.warn("시간이 다 되어 {}건을 다음 회차로 넘깁니다", due.size() - done);
                    return false;
                }
                T one = due.get(done);
                try {
                    work.accept(one);
                } catch (RuntimeException e) {
                    log.error("미결 확인 한 건을 처리하지 못했습니다. 나머지를 계속합니다", e);
                    postpone(one, onError);
                    allDone = false;
                }
            }
            return allDone;
        }

        private static <T> void postpone(T one, Consumer<T> onError) {
            try {
                onError.accept(one);
            } catch (RuntimeException e) {
                log.error("처리하지 못한 건을 뒤로 미루지도 못했습니다. 다음 회차에 다시 봅니다", e);
            }
        }
    }
}
