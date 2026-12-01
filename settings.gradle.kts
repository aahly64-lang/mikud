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
        // QR codes (pure Java) come only from Maven Central.
        exclusiveContent {
            forRepository { mavenCentral() }
            filter { includeGroup("com.google.zxing") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "Mikud"
include(":app")
