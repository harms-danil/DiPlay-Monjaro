# R8 for the car build (see mobile/build.gradle.kts). A careful setup: DiPlay's own code stays whole, with its names,
# because it reaches much of itself and the head unit's system by name (app_process entry points, hidden Android
# APIs, ECARX classes). Only the libraries it ships are shrunk: BouncyCastle, Compose, Kotlin, AndroidX.
-dontobfuscate
-dontoptimize
-keepattributes *

-keep class com.shilapi.xcertplay.** { *; }
-keep class org.concentus.** { *; }
# mDNS: Bonjour for wireless CarPlay; small, and it loads parts of itself by name.
-keep class javax.jmdns.** { *; }
