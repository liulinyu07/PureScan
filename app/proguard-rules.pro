# Keep OpenCV, ONNX Runtime & PDFBox reflection symbols if release minification is enabled later
-keep class org.opencv.** { *; }
-keep class ai.onnxruntime.** { *; }
-keep class com.tom_roush.** { *; }
-keep class com.google.mlkit.** { *; }
