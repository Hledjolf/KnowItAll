rootProject.name = "KnowItAll"

// api/: the knowitall.api contract other mods compile against. core/: game-agnostic plain Java (the portable subset, MOD-FOLDER-STANDARD.md). adapters/hytale/: the Hytale plugin.
include("api")
include("core")
if (file("adapters/hytale/build.gradle.kts").exists()) include("adapters:hytale")
// Headless runtime probes (private): a throwaway server plugin, never shipped or published.
if (file("probe/build.gradle.kts").exists()) include("probe")
