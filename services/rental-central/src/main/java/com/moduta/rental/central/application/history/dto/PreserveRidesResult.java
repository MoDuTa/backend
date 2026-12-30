package com.moduta.rental.central.application.history.dto;

import java.util.List;

/**
 * 철거 전 상세 보존의 결과
 *
 * @param mergedCount 이미 있어 합친 건수
 * @param unlinkedIds 회원 연결 없이 저장한 번호. 전에 연결을 끊은 것도 든다
 */
public record PreserveRidesResult(int receivedCount, int createdCount, int mergedCount, List<String> unlinkedIds) {}
