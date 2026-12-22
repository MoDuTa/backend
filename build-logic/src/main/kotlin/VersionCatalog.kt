import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

/** 미리 컴파일한 스크립트에서는 `libs.xxx` 접근자를 쓸 수 없어 이름으로 찾는다. */
fun Project.lib(alias: String): Provider<MinimalExternalModuleDependency> =
    extensions.getByType<VersionCatalogsExtension>().named("libs").findLibrary(alias).orElseThrow {
        IllegalArgumentException("libs.versions.toml에 '$alias'가 없습니다")
    }

fun Project.libVersion(alias: String): String =
    extensions.getByType<VersionCatalogsExtension>().named("libs").findVersion(alias).orElseThrow {
        IllegalArgumentException("libs.versions.toml에 '$alias' 판이 없습니다")
    }.requiredVersion
