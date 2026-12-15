// Gradle settings for the receipt scanner (AI-first, local fallback).
// NOTE: the Gradle wrapper JAR is intentionally NOT committed. CI injects Gradle 8.9
// through `gradle/actions/setup-gradle` (see .github/workflows/). If you build locally,
// use your own Gradle 8.9+ installation: `gradle testDebugUnitTest assembleDebug`.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "receipt_ocr"
include(":app")
