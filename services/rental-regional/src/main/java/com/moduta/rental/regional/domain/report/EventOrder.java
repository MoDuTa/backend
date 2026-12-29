package com.moduta.rental.regional.domain.report;

import java.util.Comparator;

/**
 * 한 대여에서 단말 사건의 앞뒤. 시각이 아니라 사건 순번으로 비교하고, 단말이 바뀌었으면 새 단말의 사건이 뒤다(S3, D-RNT-175).
 *
 * @param deviceOrder 단말의 앞뒤. 대여를 승인한 단말이 0이고 자전거에 지금 달린 단말이 가장 크다
 * @param eventSeq 그 단말의 사건 순번
 */
public record EventOrder(int deviceOrder, long eventSeq) implements Comparable<EventOrder> {

    @Override
    public int compareTo(EventOrder other) {
        return Comparator.comparingInt(EventOrder::deviceOrder)
                .thenComparingLong(EventOrder::eventSeq)
                .compare(this, other);
    }
}
