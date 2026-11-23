# Munin release keep-rules.
#
# STATUS: written, NOT enabled. `isMinifyEnabled` is still false in app/build.gradle.kts.
#
# These rules exist now because the known risk is that late-enabling minification breaks
# Room, MediaPipe and SQLCipher, all of which resolve things reflectively or through JNI. Writing the
# rules is desk work; proving they are sufficient is not — R8 failures of this kind do not show up at
# build time, they show up as a ClassNotFoundException or an UnsatisfiedLinkError on a device, on the
# one code path nobody exercised. Flipping the switch without that check would trade a large, honest
# APK for a small one that might not open the vault.
#
# Before enabling, on a real device with a release build:
#   1. Cold start, complete onboarding, grant accessibility.
#   2. Capture at least one reel end to end and confirm it reaches Consumed.
#   3. Open Recall and run a search (exercises FTS + the vector index).
#   4. Install a model file and confirm it loads (exercises the MediaPipe JNI path).
#   5. Back up, then restore onto a fresh install (exercises SQLCipher + the archive codec).
#   6. Delete one memory, then erase everything (exercises the cascade and the blob store).
#   7. Lock and unlock with the biometric app-lock (exercises the Keystore-bound cipher).
# Any of those failing under minification and passing without it is an R8 problem, not a code one.

# --- Keep line numbers so a crash-log stack trace stays readable ------------------------------
# The crash log is local-only and zero-egress; an obfuscated trace in it helps nobody, since
# there is no server-side mapping file to deobfuscate against.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Annotations and generic signatures are load-bearing for Room, Hilt and kotlinx-serialization.
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keepattributes RuntimeVisibleTypeAnnotations,AnnotationDefault
-keepattributes Signature,InnerClasses,EnclosingMethod,Exceptions

# --- Room -------------------------------------------------------------------------------------
# Room generates `*_Impl` classes and looks them up BY NAME at runtime. Renaming one turns database
# construction into a RuntimeException with a message about a missing implementation.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class **_Impl { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep @androidx.room.Database class * { *; }
-keep @androidx.room.TypeConverter class * { *; }
-keepclassmembers class * {
    @androidx.room.* <methods>;
}
-dontwarn androidx.room.paging.**

# --- SQLCipher --------------------------------------------------------------------------------
# JNI: the native library resolves these by their exact fully-qualified names. Obfuscate them and the
# link fails at open() — i.e. the vault does not open at all.
-keep class net.sqlcipher.** { *; }
-keep class net.sqlcipher.database.** { *; }
-dontwarn net.sqlcipher.**

# --- MediaPipe / LiteRT (on-device models) -----------------------------------------------------
# Same reasoning: tasks-text, tasks-genai and tasks-vision cross into native code, and the protobuf
# runtime they carry resolves message classes reflectively.
-keep class com.google.mediapipe.** { *; }
-keep class com.google.protobuf.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.protobuf.**
-keep class com.google.android.odml.** { *; }
-dontwarn com.google.android.odml.**

# --- Hilt / Dagger ----------------------------------------------------------------------------
-keep class dagger.hilt.** { *; }
-keep class * extends dagger.hilt.internal.GeneratedComponent { *; }
-keepclasseswithmembers class * {
    @javax.inject.Inject <init>(...);
}
-dontwarn dagger.hilt.**

# --- WorkManager ------------------------------------------------------------------------------
# Workers are instantiated by name from persisted work specs, including specs enqueued by a PREVIOUS
# install. Renaming a worker orphans already-scheduled work rather than failing loudly.
-keep class * extends androidx.work.ListenableWorker { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }

# --- AccessibilityService ---------------------------------------------------------------------
# Declared in the manifest and constructed by the system by name. This is the capture spine; if it
# cannot be constructed, Munin silently stops capturing with no error anywhere.
-keep class app.munin.recorder.service.** { *; }

# --- Kotlin / coroutines ----------------------------------------------------------------------
-keepclassmembers class kotlin.Metadata { *; }
-dontwarn kotlinx.coroutines.**
-keepclassmembernames class kotlinx.** { volatile <fields>; }

# --- Compose ----------------------------------------------------------------------------------
# Compose ships its own consumer rules; this only silences warnings from the tooling artifacts that
# are not present in a release build.
-dontwarn androidx.compose.ui.tooling.**

# --- Munin domain models ---------------------------------------------------------------------
# The backup codec addresses entity columns BY NAME (see MemoryBackupCodec), so an archive written by
# an unminified build must stay readable by a minified one and vice versa. Renaming these fields
# would make existing backups silently unrestorable, which is exactly what this rule prevents.
-keep class app.munin.core.model.** { *; }
-keep class app.munin.core.database.entity.** { *; }

# --- Firebase AI Logic on-device bridge --------------------------------------------------------
# OnDeviceBridge creates Google's Gemini Nano component by name, because the class is internal to its
# library, and Firebase creates Munin's registrar by the name in the manifest.
-keep class com.google.firebase.ai.ondevice.FirebaseAIOnDeviceComponent { <init>(); }
-keep class app.munin.core.ai.ondevice.MuninOnDeviceRegistrar { <init>(); }

# Gemini Nano's structured output finds each output's generated companion by the output class's own name,
# and fills it through its members, so neither may be renamed.
-keep class app.munin.core.ai.inference.CardDraft* { *; }
-keep class app.munin.core.ai.inference.ReelSummary* { *; }
-keep class app.munin.core.ai.inference.Translation* { *; }
-keep class app.munin.core.ai.inference.SensitivityVerdict* { *; }
-keep class app.munin.core.ai.inference.QueryPlan* { *; }
-keep class app.munin.core.ai.inference.QuizItem* { *; }
-keep class app.munin.core.ai.inference.TopicPoint* { *; }
-keep class app.munin.core.ai.inference.TopicDigest* { *; }
-keep class app.munin.core.ai.inference.FrameNote* { *; }
-keep enum app.munin.core.ai.inference.TimeWindow { *; }
