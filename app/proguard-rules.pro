# Liner Android R8 / ProGuard rules
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, Exceptions

# Kotlinx Serialization (public models + private endpoint DTOs)
-keepattributes RuntimeVisibleAnnotations, AnnotationDefault
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keep,includedescriptorclasses class com.tryliner.mobile.**$$serializer { *; }
-keepclassmembers class com.tryliner.mobile.** {
    *** Companion;
}
-keepclasseswithmembers class com.tryliner.mobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.tryliner.mobile.core.model.** { *; }

# Room SQLite generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep class com.tryliner.mobile.core.storage.** { *; }

# Chicory pure-JVM WebAssembly runtime (signer.wasm)
-keep class com.dylibso.chicory.** { *; }
-dontwarn com.dylibso.chicory.**

# BouncyCastle Argon2id PoW
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters** { *; }
-dontwarn org.bouncycastle.**

# Media3 / ExoPlayer & OkHttp / Coil 3
-dontwarn androidx.media3.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn java.lang.invoke.StringConcatFactory
