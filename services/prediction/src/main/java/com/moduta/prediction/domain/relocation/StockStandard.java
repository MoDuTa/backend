package com.moduta.prediction.domain.relocation;

/** 대여소 하나의 재고 기준 */
public record StockStandard(String stationId, int minStock, int optimalStock, int maxStock) {

    public boolean isWithin(int rackCount) {
        return 0 <= minStock && minStock <= optimalStock && optimalStock <= maxStock && maxStock <= rackCount;
    }
}
