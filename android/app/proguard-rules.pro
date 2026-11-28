# The engine's JNI entry points and callbacks are kept by core:engine's
# consumer rules. kotlinx.serialization keeps its generated serializers
# through the rules bundled with the library.

# Navigation routes are serializable classes looked up by name.
-keep @kotlinx.serialization.Serializable class io.github.xnick417x.hatch.app.** { *; }

# Readable stack traces in Play Console crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# JSch loads cipher, key-exchange and signature classes reflectively by name.
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.apache.commons.net.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.auth.**
-dontwarn org.bouncycastle.**
-dontwarn com.sun.jna.**
