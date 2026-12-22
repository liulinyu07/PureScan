# Keep OpenCV, LiteRT & PDFBox reflection symbols if release minification is enabled later
-keep class org.opencv.** { *; }
-keep class org.tensorflow.lite.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class com.tom_roush.** { *; }
-keep class com.google.mlkit.** { *; }
