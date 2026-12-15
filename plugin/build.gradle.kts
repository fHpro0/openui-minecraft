plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
}

dependencies {
    // Compile against the oldest API we support (1.21.11, still the #2 version on bStats
    // and the first widely run version with the Dialog API); run on the newest.
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    implementation(project(":lang"))
    // Loaded by Paper at runtime from Maven Central (plugin.yml "libraries"), not shaded.
    compileOnly("com.anthropic:anthropic-java:3.16.0")
    // Tests parse every bundled and demo program against the Minecraft library (no server needed).
    testImplementation("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    testImplementation("com.google.code.gson:gson:2.11.0")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks {
    test {
        useJUnitPlatform()
        systemProperty("oui.root", rootProject.projectDir.absolutePath)
        testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
    processResources {
        filesMatching("plugin.yml") { expand("version" to project.version) }
    }
    shadowJar {
        archiveFileName.set("OpenUI.jar")
    }
    build { dependsOn(shadowJar) }
}
