pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "moduta-backend"

include(
    ":common:core",
    ":common:web",
    ":common:client",
    ":common:event",
    ":common:persistence",
    ":common:tenant",
    ":common:scheduler",
    ":common:test-support",
)

include(":gateway")

// 중앙 서비스
include(
    ":services:account",
    ":services:tenant",
    ":services:policy",
    ":services:notification",
    ":services:billing",
    ":services:payment",
    ":services:settlement",
    ":services:mileage",
    ":services:statistics",
    ":services:simulator",
    ":services:rental-central",
)

// 지역 서비스
include(
    ":services:rental-regional",
    ":services:station",
    ":services:bike",
    ":services:integration",
    ":services:field-ops",
    ":services:report",
    ":services:prediction",
)
