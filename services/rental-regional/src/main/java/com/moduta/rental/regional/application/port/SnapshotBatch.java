package com.moduta.rental.regional.application.port;

import java.util.List;

/**
 * 원본이 준 상세 한 묶음.
 *
 * @param snapshots 계약에 맞는 것. 원본에 없는 번호는 빠진다
 * @param rejectedCount 값이 계약과 달라 뺀 건수
 */
public record SnapshotBatch<T>(List<T> snapshots, int rejectedCount) {}
