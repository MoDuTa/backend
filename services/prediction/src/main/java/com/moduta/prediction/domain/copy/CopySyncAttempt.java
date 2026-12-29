package com.moduta.prediction.domain.copy;

import java.time.LocalDate;

/**
 * 사본 대조의 시도 한 번
 *
 * @param attemptNo 그날의 몇 번째 시도인지. 1부터
 */
public record CopySyncAttempt(LocalDate syncDate, int attemptNo) {}
