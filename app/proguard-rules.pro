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

# Inicio de sesión con Google y permiso de Drive (nube opcional)
-keep class com.google.android.gms.auth.api.identity.** { *; }
-dontwarn com.google.android.gms.**
# Subidas en segundo plano: WorkManager crea el trabajador por reflexión
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
# Escuchar juntos: el cliente MQTT crea clases por reflexión y se rompería al ofuscar
-keep class org.eclipse.paho.** { *; }
-dontwarn org.eclipse.paho.**
