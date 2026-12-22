/** 모듈 사이 의존 규칙(docs/백엔드_디렉터리_설계.md 3장)을 어기면 빌드를 실패시킨다. */
abstract class CheckModuleDependencies : DefaultTask() {
    @get:Input
    abstract val modulePath: Property<String>

    @get:Input
    abstract val dependencyPaths: SetProperty<String>

    @TaskAction
    fun check() {
        val self = modulePath.get()
        val broken = dependencyPaths.get().filterNot { isAllowed(self, it) }.sorted()
        if (broken.isNotEmpty()) {
            throw GradleException("$self 모듈이 의존하면 안 되는 모듈: ${broken.joinToString()} (docs/백엔드_디렉터리_설계.md 3장)")
        }
    }

    private fun isAllowed(self: String, target: String): Boolean =
        when {
            self == target -> true
            self == ":gateway" -> target == ":common:core"
            else -> target.startsWith(":common:")
        }
}

val checkModuleDependencies = tasks.register<CheckModuleDependencies>("checkModuleDependencies") {
    description = "모듈 사이 의존 규칙을 검사합니다."
    group = LifecycleBasePlugin.VERIFICATION_GROUP
    modulePath = project.path
    dependencyPaths = provider {
        configurations
            .filterNot { it.name.startsWith("test") }
            .flatMap { it.dependencies.withType<ProjectDependency>() }
            .map { it.path }
            .toSet()
    }
}

plugins.withType<JavaBasePlugin> {
    tasks.named("check") {
        dependsOn(checkModuleDependencies)
    }
}
