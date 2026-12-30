plugins {
    java
}

sourceSets.main {
    java.setSrcDirs(listOf("src"))
}

// Mindustry v8 version to compile against (v160 = Mindustry v8 stable release).
// Valid values: "latest", "be", or "v<number>" (e.g. "v160", "v160.3")
val mindustryVersion = "v160"
val isWindows = System.getProperty("os.name").lowercase().contains("windows")
val sdkRoot: String? = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
val projectName = project.name

repositories {
    // Official Mindustry Java Mod Template Ivy repository: downloads dependencies.jar directly from GitHub Releases.
    exclusiveContent {
        forRepository {
            ivy {
                url = uri("https://github.com/")
                patternLayout {
                    val pattern = when (mindustryVersion) {
                        "latest" -> "/[organisation]/[module]/releases/[revision]/download/dependencies.jar"
                        "be" -> "/[organisation]/[module]/releases/download/master/[revision].jar"
                        else -> "/[organisation]/[module]/releases/download/[revision]/dependencies.jar"
                    }
                    val path = pattern.substring(0, pattern.lastIndexOf('/'))

                    artifact("$path/[classifier].jar")
                    artifact(pattern.replaceFirst(Regex("""\.jar$"""), "(-[classifier]).jar"))
                }
                metadataSources { artifact() }
            }
        }
        filter {
            if (mindustryVersion == "be") {
                includeVersion("Anuken", "MindustryBuilds", "latest")
            } else {
                includeVersion("Anuken", "Mindustry", mindustryVersion)
            }
        }
    }

    mavenCentral()
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

dependencies {
    compileOnly(if (mindustryVersion == "be") "Anuken:MindustryBuilds:latest" else "Anuken:Mindustry:$mindustryVersion")
}

tasks.jar {
    archiveFileName.set("${projectName}Desktop.jar")

    from(configurations.runtimeClasspath.map { files ->
        files.map { if (it.isDirectory) it else zipTree(it) }
    })

    from(projectDir) {
        include("mod.hjson")
        include("icon.png")
    }

    from("assets/") {
        include("**")
    }
}

val jarAndroid = tasks.register("jarAndroid") {
    dependsOn(tasks.jar)

    doLast {
        val sdk = sdkRoot?.let { File(it) }
        if (sdk == null || !sdk.exists()) {
            throw GradleException("No valid Android SDK found. Ensure that ANDROID_HOME is set to your Android SDK directory.")
        }

        val platformRoot = File(sdk, "platforms").listFiles()
            ?.sortedDescending()
            ?.firstOrNull { File(it, "android.jar").exists() }
            ?: throw GradleException("No android.jar found. Ensure that you have an Android platform installed.")

        val d8Name = if (isWindows) "d8.bat" else "d8"
        val buildToolsD8 = File(sdk, "build-tools").listFiles()
            ?.sortedDescending()
            ?.map { File(it, d8Name) }
            ?.firstOrNull { it.exists() }
        val d8 = buildToolsD8?.absolutePath ?: d8Name

        val classpath = (configurations.compileClasspath.get().files +
            configurations.runtimeClasspath.get().files +
            File(platformRoot, "android.jar"))

        val command = buildList {
            add(d8)
            classpath.forEach { addAll(listOf("--classpath", it.path)) }
            addAll(listOf("--min-api", "21"))
            addAll(listOf("--output", "${projectName}Android.jar"))
            add("${projectName}Desktop.jar")
        }

        val exitCode = ProcessBuilder(command)
            .directory(layout.buildDirectory.dir("libs").get().asFile)
            .inheritIO()
            .start()
            .waitFor()

        if (exitCode != 0) throw GradleException("d8 failed with exit code $exitCode")
    }
}

tasks.register<Jar>("deploy") {
    dependsOn(jarAndroid, tasks.jar)
    archiveFileName.set("$projectName.jar")

    val libs = layout.buildDirectory.dir("libs")
    from(provider {
        listOf(
            zipTree(libs.get().file("${projectName}Desktop.jar")),
            zipTree(libs.get().file("${projectName}Android.jar"))
        )
    })

    doLast {
        libs.get().file("${projectName}Android.jar").asFile.delete()
    }
}
