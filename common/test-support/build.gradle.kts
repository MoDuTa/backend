plugins {
    id("moduta.common-library")
}

dependencies {
    api(projects.common.core)
    api(libs.spring.boot.starter.test)
    api(libs.spring.boot.testcontainers)
    api(libs.testcontainers.postgresql)
}

// 시험 컨테이너도 로컬과 같은 스키마·계정 스크립트를 쓴다
tasks.processResources {
    from(rootProject.layout.projectDirectory.file("local/init-schemas.sql"))
    val postgresImage = "postgres:${libs.versions.image.postgres.get()}"
    inputs.property("postgresImage", postgresImage)
    filesMatching("moduta-test-images.properties") {
        expand("postgresImage" to postgresImage)
    }
}
