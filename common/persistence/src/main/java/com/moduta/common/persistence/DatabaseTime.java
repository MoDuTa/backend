package com.moduta.common.persistence;

import java.time.Instant;

/**
 * DB에 저장한 기한을 판정하고 계산할 때 쓰는 현재 시각(디렉터리 설계 4.7).
 *
 * <p>pod마다 시계가 어긋나도 판정이 뒤집히지 않도록 두 pod가 함께 보는 DB의 시각을 준다. 로그, 번호, 재시도, 오래된 행 정리는 {@code Clock}을 쓴다.
 *
 * <p>한 기능에서 한 번만 읽어 판정과 저장에 같은 값을 쓴다. 행을 잠그고 판정하면 잠근 다음에 읽는다.
 */
@FunctionalInterface
public interface DatabaseTime {

    /** 부른 순간의 DB 시각. 트랜잭션 안에서 불러도 트랜잭션을 시작한 시각이 아니다. */
    Instant now();
}
