// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.compose.compiler) apply false
  alias(libs.plugins.kotlin.serialization) apply false
}

// Avoid macOS iCloud Desktop sync duplicating build intermediates ("* 2.class").
if (rootDir.absolutePath.contains("/Desktop/")) {
  val tmpBuildRoot = file("/tmp/phonedeck-android-build")
  layout.buildDirectory.set(tmpBuildRoot.resolve("root"))
  subprojects {
    layout.buildDirectory.set(tmpBuildRoot.resolve(name))
  }
}
