# Used only with -Pmeridian.releaseTest=true. The test APK does not carry its own copy of classes
# the app already has, so R8 must keep the ones the tests and the AndroidX runner call.
# Meridian's internals, Ktor, SQLDelight and serialization still go through R8 as in a real app.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class io.meridian.* { public *; }
-keep class io.meridian.storage.sqlite.* { public *; }
-keep class io.meridian.sample.** { *; }
