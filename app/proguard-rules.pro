# Add project specific ProGuard rules here.
# Preserve source file and line numbers for readable crash stack traces.
-keepattributes SourceFile,LineNumberTable

# Preserve WebView JavaScript interfaces (if any are added/used).
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# NewPipeExtractor & embedded Rhino JavaScript engine (used for YouTube n-param & signatureCipher)
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.jsoup.**
-dontwarn com.grack.nanojson.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.StringConcatFactory
