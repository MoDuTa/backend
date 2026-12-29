package com.moduta.prediction.application.collect;

import com.moduta.prediction.domain.relocation.RelocationDone;
import com.moduta.prediction.domain.relocation.RelocationDoneRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PRD-03 재고·이용 기록 남기기(4단계, 재배치 완료). AI 입력이 아니라 예측 오차의 트럭 재배치 순재고 변화량에 쓴다(D-PRD-24). */
@Service
@RequiredArgsConstructor
public class RecordRelocationDone {

    private final RelocationDoneRepository relocations;

    @Transactional
    public void execute(RelocationDone relocation) {
        relocations.insertIfAbsent(relocation);
    }
}
