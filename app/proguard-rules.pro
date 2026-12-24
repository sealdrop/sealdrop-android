# Keep BouncyCastle post-quantum ML-KEM-768, X25519, SHAKE256, SHA3, and HKDF primitives
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Keep SealDrop core & vault models and kotlinx.serialization metadata
-keepattributes *Annotation*, InnerClasses, Signature
-keep class io.sealdrop.core.** { *; }
-keep class io.sealdrop.app.security.** { *; }
-keep,includedescriptorclasses class io.sealdrop.**$$serializer { *; }
-keepclassmembers class io.sealdrop.** {
    *** Companion;
}
-keepclasseswithmembers class io.sealdrop.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp 5 / optional TLS providers
-dontwarn javax.naming.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Keep WebView @JavascriptInterface callbacks (in-app Turnstile bridge)
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
