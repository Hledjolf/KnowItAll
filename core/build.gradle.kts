// Game-agnostic plain Java: ids, records, the store and its log, the catalogue model, exact odds. No game API is
// ever on this project's classpath. Compiled for Java 17 (the portable subset).
tasks.withType<JavaCompile> { options.release.set(17) }
dependencies { "implementation"(project(":api")) }
