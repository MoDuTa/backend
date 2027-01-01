package com.moduta.rental.regional.application.schedule;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/** 주기 작업의 여러 건 가운데 하나가 실패해도 나머지를 계속한다. 끝에 던져 주기 작업 지표에 실패로 남긴다. */
@Slf4j
public final class StepFailures {

    private @Nullable RuntimeException first;

    /** @param target 실패하면 기록에 남길 이름 */
    public void run(String target, Runnable step) {
        try {
            step.run();
        } catch (RuntimeException e) {
            log.error("처리하지 못했습니다. 다음 회차에 다시 합니다: {}", target, e);
            first = first == null ? e : first;
        }
    }

    public void throwIfAny() {
        if (first != null) {
            throw first;
        }
    }
}
