package com.moduta.common.persistence.cleanup;

import java.util.function.IntUnaryOperator;

/**
 * 보관 기간이 지나면 지우는 공통 테이블(공통 API·DB 규격 10장). common:scheduler가 하루 한 번 이 빈을 모두 모아 지운다.
 *
 * @param table 로그에 남길 테이블 이름
 * @param delete 받은 수만큼만 지우고 지운 줄 수를 돌려준다. 한 번 부를 때마다 따로 커밋된다
 */
public record ExpiredRows(String table, IntUnaryOperator delete) {}
