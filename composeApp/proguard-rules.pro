-printconfiguration build/tmp/full-r8-config.txt
-verbose

# Attributes needed by serialization / generics reflection / stack traces in Crashlytics.
-keepattributes Signature, InnerClasses, EnclosingMethod, Exceptions, *Annotation*, SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# Do NOT add blanket "-keep class androidx.** / kotlin.** / okhttp3.** / io.ktor.** / com.llamatik.app.** { *; }"
# rules: they disable shrinking, obfuscation and optimization for most of the app (Play Console DEX
# optimization insight). Libraries ship their own consumer rules; only keep what is reached reflectively or from JNI.

-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * { @androidx.annotation.Keep *; }

# JNI: native code (llama_jni.cpp, multimodal_jni.cpp, stable_diffusion_jni.cpp, whisper_jni.cpp) resolves
# these callbacks by method name via GetMethodID, so neither the methods nor their implementers may be renamed/removed.
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }
-keep interface com.llamatik.core.platform.GenStream { *; }
-keepclassmembers class * implements com.llamatik.core.platform.GenStream { *; }
-keep class com.llamatik.core.platform.StableDiffusionBridge$NativeProgressAdapter { *; }
-keep class com.llamatik.core.platform.*Bridge { *; }
-keep class com.llamatik.core.platform.LlamaSession { *; }

-dontwarn java.nio.**
-dontwarn java.lang.**
-keepattributes Signature, Exceptions, Annotation

# Firebase
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**
# https://support.appsflyer.com/hc/en-us/articles/210289286#6-using-proguard-with-uninstall-tracking
-keep public class com.google.firebase.iid.FirebaseInstanceId {
    public *;
}
-dontwarn com.google.j2objc.annotations.RetainedWith
-dontwarn com.google.j2objc.annotations.Weak

# Kotlin from https://medium.com/@maheshwar.ligade/progurad-for-android-kotlin-104a1169fdcd
-dontwarn kotlin.**
-keepclassmembers class **$WhenMappings {
    <fields>;
}
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
}

# Kotlin Couroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}


-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn java.awt.event.ActionListener
-dontwarn java.net.http.HttpClient$Builder
-dontwarn java.net.http.HttpClient$Redirect
-dontwarn java.net.http.HttpClient$Version
-dontwarn java.net.http.HttpClient
-dontwarn java.net.http.HttpConnectTimeoutException
-dontwarn java.net.http.HttpRequest$BodyPublisher
-dontwarn java.net.http.HttpRequest$BodyPublishers
-dontwarn java.net.http.HttpRequest$Builder
-dontwarn java.net.http.HttpRequest
-dontwarn java.net.http.HttpResponse$BodyHandler
-dontwarn java.net.http.HttpResponse
-dontwarn java.net.http.HttpTimeoutException
-dontwarn java.net.http.WebSocket$Builder
-dontwarn java.net.http.WebSocket$Listener
-dontwarn java.net.http.WebSocket
-dontwarn javax.swing.SwingUtilities
-dontwarn javax.swing.Timer
-dontwarn org.slf4j.impl.StaticLoggerBinder

# Ktor & Kamel related
-dontwarn io.ktor.utils.io.core.CloseableJVMKt

# Ktor Java HTTP Client Engine related (if you use it explicitly or a library does)
# These are needed if your minSdk is below 26 and Ktor attempts to use the Java 11+ HTTP client
-dontwarn java.net.http.**

# General Ktor rules (often helpful)
-dontwarn io.ktor.**

# Kamel (if not covered by general Ktor rules, add more specific ones if needed)
-dontwarn io.kamel.core.**

-dontwarn nl.adaptivity.xmlutil.jdk.**
-dontwarn java.lang.invoke.MethodHandle
-dontwarn nl.adaptivity.xmlutil.XmlStreaming
-dontwarn nl.adaptivity.xmlutil.StAXStreamingFactory
-dontwarn nl.adaptivity.xmlutil.AndroidStreamingFactory
-dontwarn org.codehaus.stax2.**
-dontwarn io.ktor.utils.io.jvm.javaio.PollersKt
