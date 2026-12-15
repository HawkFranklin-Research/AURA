# R8 optimization & obfuscation rules for AURA release builds.
# Keep rules are scoped strictly to reflection/JNI boundaries so R8 can
# aggressively shrink, optimize, and obfuscate the rest of the DEX.

# Preserve stack trace line numbers for Play Console deobfuscation (mapping.txt)
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,*Annotation*

# Gson serialized data models (ModelAllowlist, SharedModel, OpenRouter, ConfigValue)
-keep class com.hawkfranklin.aura.data.ModelAllowlist { *; }
-keep class com.hawkfranklin.aura.data.AllowedModel { *; }
-keep class com.hawkfranklin.aura.data.DefaultConfig { *; }
-keep class com.hawkfranklin.aura.data.ConfigValue** { *; }
-keep class com.hawkfranklin.aura.hotspot.SharedModel { *; }
-keep class com.hawkfranklin.aura.data.openrouter.** {
  @com.google.gson.annotations.SerializedName <fields>;
}
-keepclassmembers class * {
  @com.google.gson.annotations.SerializedName <fields>;
}

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
  *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
  kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.hawkfranklin.aura.**$$serializer { *; }
-keepclassmembers class com.hawkfranklin.aura.** {
  *** Companion;
}
-keepclasseswithmembers class com.hawkfranklin.aura.** {
  kotlinx.serialization.KSerializer serializer(...);
}

# LiteRT-LM & TFLite native JNI bindings
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class org.tensorflow.lite.** { *; }

# WebRTC Android native JNI bindings (libjingle_peerconnection_so.so)
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**

# Protobuf Lite (DataStore schemas)
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# OkHttp / Conscrypt / OpenID AppAuth optional platform references
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
-dontwarn kotlin.reflect.jvm.internal.**
