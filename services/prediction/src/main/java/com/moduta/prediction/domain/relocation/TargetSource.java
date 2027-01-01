package com.moduta.prediction.domain.relocation;

/** 센터의 방향과 목표 재고가 어디서 왔는지 */
public enum TargetSource {
    /** 전체 계획의 초기 목표. 계획을 받은 뒤 아직 트럭 목표를 받지 않았다 */
    PLAN,
    /** 가장 최근에 받은 트럭 목표 */
    TARGET
}
