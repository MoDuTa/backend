package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.bike.LongUnrecovered;
import java.time.OffsetDateTime;

/** EV-RNT-04 장기 미회수 변경 */
public interface LongUnrecoveredEventPort {

    /**
     * 장기 미회수 표시를 알린다. 다시 보낼 때도 같은 변경 차수로 부른다.
     *
     * @param sentAt 보내는 시각. 표시가 바뀐 시각은 {@code change}에 있다
     */
    void publishChanged(LongUnrecovered change, OffsetDateTime sentAt);
}
