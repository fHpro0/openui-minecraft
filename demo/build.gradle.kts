// The demo game (hub + skyblock) for ./gradlew runDemo. It is an ordinary Paper plugin that
// builds on OpenUI's public API: NPC tags, screens, Query/Mutation tools.
plugins {
    java
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly(project(":plugin"))
    compileOnly(project(":lang"))
}

tasks {
    processResources {
        filesMatching("plugin.yml") { expand("version" to project.version) }
    }
    jar {
        archiveFileName.set("OpenUIDemo.jar")
    }
}

tasks.withType<JavaCompile>().configureEach { options.compilerArgs.add("-Xlint:deprecation") }
