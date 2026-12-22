plugins {
    id("moduta.java")
    id("org.springframework.boot")
}

dependencies {
    implementation(lib("spring-boot-starter-actuator"))
    runtimeOnly(lib("micrometer-registry-prometheus"))
    // gateway는 WebFlux라 넣지 않는다
    if (project.path != ":gateway") {
        implementation(lib("springdoc-webmvc-ui"))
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
