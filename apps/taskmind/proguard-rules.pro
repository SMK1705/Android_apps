# R8 keep rules for the shrunk (published) build — enabled only with -Pshrink (see build.gradle.kts).
#
# Strategy for a first, low-risk pass: shrink dead code + resources, but DON'T obfuscate. Renaming is
# what silently breaks reflection (Moshi, JNI look-ups by name); skipping it removes most of the risk
# while still stripping the bulk of the unused-code weight. Obfuscation can be a later, separately-tested
# step. Hilt / Room / Retrofit / OkHttp / Compose ship their own consumer rules inside their artifacts,
# which R8 applies automatically — we only add what THIS app needs on top.

-dontobfuscate

# Preserve the metadata R8 strips by default. @kotlin.Metadata is what Moshi's KotlinJsonAdapterFactory
# reads to recognise a class as Kotlin — without it Moshi falls back to a reflective adapter that throws
# "Cannot serialize Kotlin type …" (device-verified: it crashed the Ask/Settings screens). Signature keeps
# generic types (List<AskIntent>); InnerClasses/EnclosingMethod keep nested models (StoredConversation$StoredTurn).
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, RuntimeVisibleTypeAnnotations, AnnotationDefault, Signature, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }

# --- App models serialized by Moshi (reflective KotlinJsonAdapterFactory) or persisted by Room ---
# The reflective adapter reads fields by name at runtime, so their members must survive shrinking. Room
# entities are handled by Room's generated code, but keeping them is cheap insurance. This covers the
# @JsonClass codegen models too (AskIntent, extraction LlmItem/LlmResponse) and the plain data classes
# that have NO @JsonClass and rely purely on reflection (AskConversationStore's StoredConversation/
# StoredTurn, the Gmail DTOs).
-keep class com.rajasudhan.taskmind.data.model.** { *; }
-keep class com.rajasudhan.taskmind.data.source.email.** { *; }
-keep class com.rajasudhan.taskmind.data.source.understanding.** { *; }
-keep class com.rajasudhan.taskmind.data.source.AskConversationStore$* { *; }

# Any @JsonClass-annotated model anywhere, plus @Json-mapped fields — belt and braces for Moshi.
-keep @com.squareup.moshi.JsonClass class * { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
}

# --- Native / JNI libraries: native code resolves these classes and methods by name ---
# Stripping something the .so calls back into would crash only at runtime, which CI can't catch, so keep
# the ML/crypto libs whole. They're native-heavy; the dex win comes from the rest of the app anyway.
-keep class net.zetetic.** { *; }
-keep class com.google.mediapipe.** { *; }
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.mlkit.**

# whisper.cpp JNI bridge (loaded via System.loadLibrary; called by name from native).
-keep class com.rajasudhan.taskmind.data.source.transcription.** { *; }

# --- Coroutines internals occasionally touched reflectively ---
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.internal.MainDispatcherFactory { *; }
