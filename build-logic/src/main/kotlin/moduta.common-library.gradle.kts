plugins {
    id("moduta.java")
    `java-library`
    `java-test-fixtures`
}

// 실행 jar의 BOOT-INF/lib에서 바깥 라이브러리와 이름이 겹치지 않게 한다
base {
    archivesName = "common-${project.name}"
}

dependencies {
    testFixturesImplementation(platform(lib("spring-boot-bom")))
    testFixturesCompileOnly(lib("jspecify"))
}
