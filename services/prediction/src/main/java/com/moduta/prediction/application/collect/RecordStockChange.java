package com.moduta.prediction.application.collect;

import com.moduta.prediction.domain.stock.StationStockRepository;
import com.moduta.prediction.domain.stock.StockChange;
import com.moduta.prediction.domain.stock.StockHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PRD-03 재고·이용 기록 남기기(1단계, 재고). 대여소 사본에 없는 대여소도 남긴다(E1). */
@Service
@RequiredArgsConstructor
public class RecordStockChange {

    private final StockHistoryRepository histories;
    private final StationStockRepository stocks;

    /** 늦게 온 작은 차수는 기록만 하고 최신 재고는 바꾸지 않는다. */
    @Transactional
    public void execute(StockChange change) {
        histories.save(change);
        stocks.upsertIfNewer(change);
    }
}
