pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = "FadCastVerification"

// Only production inputs of the single debug lab variant. No app/root or test configurations.
gradle.beforeProject {
    val labInputs = setOf("debugCompileClasspath", "debugRuntimeClasspath", "debugAnnotationProcessorClasspath", "coreLibraryDesugaring", "androidJdkImage")
    dependencyLocking.lockMode.set(LockMode.STRICT)
    configurations.configureEach { if (name in labInputs) resolutionStrategy.activateDependencyLocking() }
    tasks.register("resolveLabInputs") {
        doLast { labInputs.sorted().forEach { key ->
            val conf = configurations.getByName(key); require(conf.isCanBeResolved)
            conf.incoming.resolutionResult.allDependencies.filterIsInstance<org.gradle.api.artifacts.result.UnresolvedDependencyResult>().firstOrNull()?.let { throw it.failure }
            logger.lifecycle("locked input: $key")
        } }
    }
}
