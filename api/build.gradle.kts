// The knowitall.api contract (1.3): what other mods compile against. Plain Java 17, no game API.
tasks.withType<JavaCompile> { options.release.set(17) }
