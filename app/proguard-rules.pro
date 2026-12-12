# OpenCV: Java classes are called from native code by name.
-keep class org.opencv.** { *; }
-dontwarn org.opencv.**
# Our core models are serialised by hand; keep enums' names stable.
-keepclassmembers enum app.neatscan.** { *; }
