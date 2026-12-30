package com.moduta.rental.regional.application.device;

import java.util.List;
import java.util.Set;

/**
 * 사건을 처리한 결과. 어디에도 없는 순번은 저장했거나 이미 저장한 것이다.
 *
 * @param ackSeq 올린 뒤의 확인 순번
 * @param discardedSeqs 서명이나 소속이 맞지 않아 버린 순번
 * @param heldSeqs 판정을 미뤄 저장하지 않은 순번
 */
record RecordedEvents(long ackSeq, List<Long> discardedSeqs, Set<Long> heldSeqs) {}
