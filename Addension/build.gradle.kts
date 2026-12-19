// Base integer version; in CI, GITHUB_RUN_NUMBER is added so every build strictly increases the version
// and CloudStream automatically offers updates without manual bumps. Override with -PpluginVersion=<int>.
val baseVersion = 43
val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.takeIf { it > 0 }
version = providers.gradleProperty("pluginVersion").orNull?.toIntOrNull()
    ?: if (ciRunNumber != null) baseVersion + ciRunNumber else baseVersion
cloudstream {
    description = "Combine any number of Stremio addons: merged catalogs, separate search rows, metadata, " +
        "subtitles and streams, with filtering, sorting and a no-code visual stream-label designer. " +
        "Open the plugin settings to add addons."
    authors = listOf("Addension")

    /**
     * Status int as one of the following:
     * 0: Down
     * 1: Ok
     * 2: Slow
     * 3: Beta-only
     **/
    status = 1

    tvTypes = listOf("Movie", "TvSeries", "Anime", "Live", "AudioBook", "Others")

    requiresResources = false
    language = "en"

    iconUrl = "https://raw.githubusercontent.com/Stremio/stremio-web/development/images/icon.png"
}

android {
    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    // Compile against the Activity Result API supplied by CloudStream's AndroidX host app.
    compileOnly("androidx.activity:activity:1.9.3")
    // Icon paths use AndroidX's SVG path parser supplied by the CloudStream host app.
    compileOnly("androidx.core:core:1.15.0")
    // Stream regex filtering uses java.util.regex.Pattern with static safety checks so no
    // unbundled third-party dependency is required inside the .cs3 dex.
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.core:core:1.15.0")
    // Renders Android views on the JVM to produce screenshots of settings pages for review.
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.11.0")
}


tasks.withType<Test>().configureEach {
    testLogging {
        events("failed", "skipped")
        showStandardStreams = false
        showExceptions = true
        showCauses = true
        showStackTraces = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
