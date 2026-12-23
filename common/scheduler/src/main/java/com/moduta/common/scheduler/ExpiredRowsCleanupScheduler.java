package com.moduta.common.scheduler;

import com.moduta.common.persistence.cleanup.ExpiredRows;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** 보관 기간이 지난 멱등 키, 보낸 이벤트, 처리한 이벤트 기록을 하루 한 번 지운다(공통 API·DB 규격 10장). */
class ExpiredRowsCleanupScheduler {

    static final int CHUNK = 1000;
    private static final Logger log = LoggerFactory.getLogger(ExpiredRowsCleanupScheduler.class);

    private final List<ExpiredRows> targets;

    ExpiredRowsCleanupScheduler(List<ExpiredRows> targets) {
        this.targets = targets;
    }

    @Scheduled(cron = "0 30 4 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "common-cleanup", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void run() {
        RuntimeException failure = null;
        for (ExpiredRows target : targets) {
            try {
                log.info("보관 기간이 지난 줄을 지웠습니다: {} {}건", target.table(), delete(target));
            } catch (RuntimeException e) {
                // 한 테이블이 안 돼도 나머지는 지운다
                failure = keep(failure, e);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /** 오래 잠그지 않게 나눠 지운다. */
    private static long delete(ExpiredRows target) {
        long total = 0;
        int deleted;
        do {
            deleted = target.delete().applyAsInt(CHUNK);
            total += deleted;
        } while (deleted == CHUNK);
        return total;
    }

    private static RuntimeException keep(@Nullable RuntimeException first, RuntimeException next) {
        if (first == null) {
            return next;
        }
        first.addSuppressed(next);
        return first;
    }
}
