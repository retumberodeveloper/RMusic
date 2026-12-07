# Reglas de R8 para Retum Music
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class com.onda.player.PlaybackService { *; }
-keep class com.onda.player.OndaAudioProcessor { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keepclassmembers class * { @androidx.room.* <methods>; }
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# Runtime TFLite de Vocal Studio: mantiene clases JNI y nombres de tensors.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
