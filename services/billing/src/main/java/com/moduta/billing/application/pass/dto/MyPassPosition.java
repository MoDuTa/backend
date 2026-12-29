package com.moduta.billing.application.pass.dto;

import com.moduta.billing.domain.pass.PassDisplayStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;

/**
 * 내 이용권 목록에서의 자리. 보유 중은 화면 상태 순서와 최근 발급순, 승계 대기는 발급할 순서, 지난 이용권은 상태와 관계없이 최근 발급순이다.
 *
 * @param group 화면 상태의 순서
 * @param at 발급 시각. 승계 대기는 요청을 받은 시각
 * @param id 이용권 번호. 승계 대기는 저장 번호
 */
public record MyPassPosition(int group, OffsetDateTime at, String id) implements Comparable<MyPassPosition> {

    private static final Comparator<MyPassPosition> LATEST_FIRST = Comparator.comparing(MyPassPosition::at)
            .thenComparing(MyPassPosition::id)
            .reversed();
    private static final Comparator<MyPassPosition> OLDEST_FIRST =
            Comparator.comparing(MyPassPosition::at).thenComparing(MyPassPosition::id);

    /** 같은 시각이면 시간대가 달라도 같은 자리다. */
    public MyPassPosition {
        at = at.withOffsetSameInstant(ZoneOffset.UTC);
    }

    public static MyPassPosition of(PassDisplayStatus displayStatus, OffsetDateTime at, String id) {
        return new MyPassPosition(displayStatus.getListOrder(), at, id);
    }

    /** 지난 이용권은 보유 중과 승계 대기 뒤에 온다. */
    public boolean isPast() {
        return group == PassDisplayStatus.EXPIRED.getListOrder();
    }

    @Override
    public int compareTo(MyPassPosition other) {
        if (group != other.group) {
            return Integer.compare(group, other.group);
        }
        return (group == PassDisplayStatus.SUCCESSION_WAITING.getListOrder() ? OLDEST_FIRST : LATEST_FIRST)
                .compare(this, other);
    }
}
