plugins {
    id("moduta.common-library")
}

dependencies {
    api(libs.spring.boot.starter)
    // 추적 기록을 다듬는 데만 쓴다. 실행할 때는 moduta.service가 넣는다
    compileOnly(libs.spring.boot.starter.zipkin)
    compileOnly(libs.micrometer.tracing.bridge.brave)

    testImplementation(libs.spring.boot.starter.zipkin)
    testImplementation(libs.micrometer.tracing.bridge.brave)
}
