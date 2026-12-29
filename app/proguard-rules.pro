# Keep ONNX Runtime JNI classes
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Keep Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.sphere.**$$serializer { *; }
-keepclassmembers class com.sphere.** { *** Companion; }
-keepclasseswithmembers class com.sphere.** { kotlinx.serialization.KSerializer serializer(...); }

# Keep Room entities & DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Keep jump3r MP3 encoder and JTransforms (and ignore unused javax.sound references in jump3r.lowlevel)
-keep class de.sciss.jump3r.** { *; }
-dontwarn javax.sound.**
-dontwarn java.awt.**
-dontwarn edu.emory.mathcs.**
-dontwarn pl.edu.icm.**
