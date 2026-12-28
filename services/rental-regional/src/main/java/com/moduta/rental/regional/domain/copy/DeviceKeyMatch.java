package com.moduta.rental.regional.domain.copy;

/** 메시지에 적힌 단말 공개키를 자전거 사본의 키와 비교한 결과(D-RNT-105, D-RNT-146). */
public enum DeviceKeyMatch {
    CURRENT,
    /** 만료 전 이전 키 */
    PREVIOUS,
    /** 만료된 이전 키 */
    EXPIRED,
    /** 사본에 없는 키. 분실·탈취로 뺐거나 다른 단말의 키다 */
    UNKNOWN
}
