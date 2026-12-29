pluginManagement {
    repositories {
        google()
        // Google 官方 Maven Central 鏡像（避開 repo.maven.apache.org）
        maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven(url = "https://maven-central.storage-download.googleapis.com/maven2/")
    }
}
rootProject.name = "WorkCountdown"
include(":app")
