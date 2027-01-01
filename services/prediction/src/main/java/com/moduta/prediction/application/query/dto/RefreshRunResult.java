package com.moduta.prediction.application.query.dto;

import com.moduta.prediction.domain.refresh.RefreshCall;
import com.moduta.prediction.domain.refresh.RefreshRun;
import java.util.List;

/**
 * 회차와 그 회차의 호출
 *
 * @param calls API 순서대로 셋. 건너뛴 회차는 비어 있다
 */
public record RefreshRunResult(RefreshRun run, List<RefreshCall> calls) {}
