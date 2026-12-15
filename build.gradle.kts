plugins {
    `java-base` // toolchain service only, no jar
    // Dev server lives in the root project, so it does not auto-load plugin/build/libs/OpenUI.jar.
    // The dev loop (dev/dev.mjs) copies the jar into run/plugins, where PlugManX can reload it.
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

subprojects {
    group = "dev.oui"
    version = "0.1.0"

    plugins.withType<JavaPlugin> {
        extensions.configure<JavaPluginExtension> {
            // Build with JDK 25 (needed by the 26.x dev server), emit Java 21 bytecode
            // so the plugin also loads on 1.21.11 servers.
            toolchain.languageVersion.set(JavaLanguageVersion.of(25))
        }
        tasks.withType<JavaCompile>().configureEach {
            options.release.set(21)
            options.encoding = "UTF-8"
        }
    }
}

tasks.runServer {
    minecraftVersion("26.3")
    downloadPlugins {
        modrinth("plugmanx", "3.2.1")
    }
    javaLauncher.set(project.extensions.getByType<JavaToolchainService>().launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    // JetBrains Runtime: an attached debugger can hot-swap changed classes, including
    // new methods and fields, without any reload.
    jvmArgs("-XX:+AllowEnhancedClassRedefinition", "-Dcom.mojang.eula.agree=true", "-Xmx1G")
    runDirectory.set(layout.projectDirectory.dir("run"))
}

// ./gradlew runDemo: a ready-made server in demo-server/ with OpenUI and the demo plugin (a hub
// with NPCs and a welcome board that lead to three demos). On the first run the hub map comes
// from demo/maps/minihub.zip if it is there (see demo/maps/README.txt). Without it the world is
// an empty void, and the demo builds its own hub there, a floating plaza. Downloads Paper on the
// first run. Vanilla server defaults otherwise (survival, easy): the demo makes the hub
// adventure mode itself. Running it accepts the Minecraft EULA (https://aka.ms/MinecraftEULA).
// ./gradlew runDemo -Poffline   lets offline/test clients join, whitelist off (keep such a server private).
// Without it the vanilla whitelist is on: 'whitelist add <name>' in the console.
// ./gradlew runDemo -Pport=25566  another port (only used when the server folder is created).
// ./gradlew runDemo -Pdir=build/demo2  another server folder (a second demo server).
tasks.register<xyz.jpenilla.runpaper.task.RunServer>("runDemo") {
    group = "openui"
    description = "Starts a demo Paper server with OpenUI and the demo plugin (three demos in a hub)"
    dependsOn(":plugin:shadowJar", ":demo:jar")
    minecraftVersion("26.3")
    pluginJars(project(":plugin").layout.buildDirectory.file("libs/OpenUI.jar"))
    pluginJars(project(":demo").layout.buildDirectory.file("libs/OpenUIDemo.jar"))
    javaLauncher.set(project.extensions.getByType<JavaToolchainService>().launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    jvmArgs("-Dcom.mojang.eula.agree=true", "-Xmx1G")
    val dir = layout.projectDirectory.dir((project.findProperty("dir") as String?) ?: "demo-server")
    val map = layout.projectDirectory.file("demo/maps/minihub.zip").asFile
    runDirectory.set(dir)
    val offline = project.hasProperty("offline")
    val port = (project.findProperty("port") as String?) ?: "25565"
    val mapFiles = project.zipTree(map) // lazy: only read when the world is installed
    doFirst {
        val props = dir.file("server.properties").asFile
        if (!props.exists()) {
            props.parentFile.mkdirs()
            props.writeText(
                """
                motd=OpenUI demo: three demos in a hub
                server-port=$port
                online-mode=${!offline}
                white-list=${!offline}
                """.trimIndent() + "\n"
            )
            if (!offline) logger.lifecycle("The whitelist is on (vanilla default): type 'whitelist add <name>' in this console to let someone in.")
        }
        // The hub map, once: the world folder inside the zip becomes demo-server/world, without
        // the map maker's player data (the server migrates the old format by itself).
        val world = dir.dir("world").asFile
        if (!world.exists() && map.exists()) {
            val tmp = temporaryDir.resolve("map")
            tmp.deleteRecursively()
            mapFiles.visit { if (!isDirectory) copyTo(tmp.resolve(relativePath.pathString)) }
            val root = tmp.walkTopDown().first { it.resolve("level.dat").isFile }
            listOf("playerdata", "stats", "advancements", "session.lock").forEach { root.resolve(it).deleteRecursively() }
            root.copyRecursively(world)
            tmp.deleteRecursively()
            logger.lifecycle("Hub map installed from ${map.name}")
        } else if (!world.exists()) {
            // No map: an empty void world (a flat world of one air layer, no features), where the
            // demo builds its plaza at the map's coordinates (see demo/README.md).
            val void = mapOf("level-type" to "minecraft\\:flat", "generate-structures" to "false",
                "generator-settings" to """{"layers":[{"block":"minecraft:air","height":1}],"biome":"minecraft:the_void"}""")
            val lines = props.readLines().filter { l -> void.keys.none { l.startsWith("$it=") } }
            props.writeText((lines + void.map { (k, v) -> "$k=$v" }).joinToString("\n") + "\n")
            logger.lifecycle("No hub map (${map.name}): the hub world is a void, the demo builds its plaza there")
        }
    }
}
