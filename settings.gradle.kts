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

rootProject.name = "Voi2Tx"
include(":app")
// On-device language model runtime (llama.cpp). Separate from :app because whisper.cpp and llama.cpp
// each bundle their own ggml, which cannot share one CMake build.
include(":llm")
