# Liner Android R8 / ProGuard rules
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class com.tryliner.mobile.core.model.** { *; }
-keep class com.dylibso.chicory.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn com.dylibso.chicory.**
