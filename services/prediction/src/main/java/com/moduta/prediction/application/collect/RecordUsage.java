package com.moduta.prediction.application.collect;

import com.moduta.prediction.domain.usage.UsageEvent;
import com.moduta.prediction.domain.usage.UsageEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PRD-03 재고·이용 기록 남기기(2·3단계, 대여와 반납). 이벤트가 다시 와도 대여 번호마다 한 번만 센다. */
@Service
@RequiredArgsConstructor
public class RecordUsage {

    private final UsageEventRepository usages;

    @Transactional
    public void execute(UsageEvent usage) {
        usages.insertIfAbsent(usage);
    }
}
