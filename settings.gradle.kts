pluginManagement {
    repositories {
        // Google's GCS mirror of Maven Central. GitHub-hosted runners share
        // egress IPs, so repo.maven.apache.org rate-limits them with HTTP 429
        // (Too Many Requests). This mirror is not shared-IP limited, so it
        // serves the same immutable artifacts without the 429s. Maven Central
        // stays as a fallback.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        google {
            content {
                includeGroupByRegex(".*google.*")
                includeGroupByRegex(".*android.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // See note above: GCS mirror of Maven Central avoids the shared-IP 429s.
        maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        google()
        mavenCentral()
    }
}

rootProject.name = "AERON"
include(":app")
