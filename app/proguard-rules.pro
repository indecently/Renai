# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Keep ONNX Runtime JNI classes for Kokoro-82M / KittenTTS neural synthesis
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Keep MediaPipe ImageGenerator and CompatibleImageGeneratorOptions for JNI/Protobuf interop
-keep class com.google.mediapipe.tasks.vision.imagegenerator.** { *; }

# PDFBox Android treats its JPX decoder as optional; this app extracts text and does not decode JPX images.
-dontwarn com.gemalto.jp2.JP2Decoder
