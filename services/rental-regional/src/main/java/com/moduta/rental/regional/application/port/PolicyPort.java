package com.moduta.rental.regional.application.port;

import com.moduta.rental.regional.domain.copy.PolicySnapshot;

/** policy의 사본 대조·복구용 조회(API-POL-18·19). 자기 지자체 것만 묻는다. */
public interface PolicyPort {

    /** 마지막 변경 순서. 정책 이력이 아직 없는 지자체면 0이다. */
    long getLastChangeNo();

    PolicySnapshot getSnapshot();
}
