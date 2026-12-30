val mcpVersion = "1.1.1"

plugins {
  alias(libs.plugins.kotlin.jvm)
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  implementation(project(":shared"))
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}

// Self-contained jar for MCP clients: java -jar pageport-mcp-<version>.jar
tasks.register<Jar>("fatJar") {
  group = "build"
  description = "Builds the standalone Pageport MCP server jar"
  archiveBaseName.set("pageport-mcp")
  archiveVersion.set(mcpVersion)
  archiveClassifier.set("")
  destinationDirectory.set(layout.buildDirectory.dir("dist"))
  manifest {
    attributes(
      "Main-Class" to "com.pageport.notes.mcp.MainKt",
      "Implementation-Title" to "Pageport MCP server",
      "Implementation-Version" to mcpVersion,
    )
  }
  duplicatesStrategy = DuplicatesStrategy.EXCLUDE
  from(sourceSets.main.get().output)
  from(rootProject.file("LICENSE")) { into("META-INF") }
  dependsOn(configurations.runtimeClasspath)
  from({ configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map { zipTree(it) } })
  exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/MANIFEST.MF")
}
