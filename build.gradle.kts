plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    // Declaring KGP here puts our Kotlin version on the build classpath, so AGP's
    // built-in Kotlin uses it instead of the older version AGP bundles.
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.licensee) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
}

// Hard rule: no Google Play services or Firebase, not even as a transitive dependency.
// Fails dependency resolution (and so the build) as soon as one is requested anywhere.
val forbiddenGroupPrefixes = listOf(
    "com.google.android.gms",
    "com.google.firebase",
    "com.google.android.play",
    "com.google.android.datatransport",
)

subprojects {
    configurations.configureEach {
        resolutionStrategy.eachDependency {
            val group = requested.group
            if (forbiddenGroupPrefixes.any { group == it || group.startsWith("$it.") }) {
                throw GradleException(
                    "Forbidden closed-source dependency $group:${requested.name} " +
                        "in configuration '${this@configureEach.name}' of ${project.path}. " +
                        "Google Play services and Firebase are not allowed (see CONTRIBUTING.md).",
                )
            }
        }
    }
}
