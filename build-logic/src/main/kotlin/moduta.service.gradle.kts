plugins {
    id("moduta.java")
    id("org.springframework.boot")
}

dependencies {
    implementation(lib("spring-boot-starter-actuator"))
    runtimeOnly(lib("micrometer-registry-prometheus"))
    // 분산 추적. 기본은 꺼져 있고 배포 설정이 켠다(디렉터리 설계 7.9)
    runtimeOnly(lib("spring-boot-starter-zipkin"))
    // gateway는 WebFlux이고 DB가 없어 넣지 않는다
    if (project.path != ":gateway") {
        implementation(lib("springdoc-webmvc-ui"))

        // 시험 도우미. 신뢰 헤더, 스키마 비우기, 동시 실행(디렉터리 설계 4.7)
        testImplementation(testFixtures(project(":common:web")))
        testImplementation(testFixtures(project(":common:persistence")))
    }
}

// Dockerfile이 모든 모듈에서 같은 이름을 쓴다
tasks.bootJar {
    archiveFileName = "app.jar"
}

tasks.jar {
    enabled = false
}

tasks.bootRun {
    systemProperty("spring.profiles.active", "local")
    systemProperty(
        "spring.config.import",
        "file:${isolated.rootProject.projectDirectory.file("local/local.yaml").asFile.absolutePath}",
    )
}
