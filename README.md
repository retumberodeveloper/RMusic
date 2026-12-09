# RMusic

Reproductor de música local para Android, con motor de audio propio (Media3 + procesado PCM), nube opcional en **tu propio Google Drive** (sin servidor) y mucha personalización.

[![Licencia: GPL v3](https://img.shields.io/badge/Licencia-GPL%20v3-blue.svg)](LICENSE)

## Qué hace

- **Biblioteca local**, listas, favoritos, historial, letras sincronizadas y reproductor con varios estilos (RMusic 1, RMusic 2, Tocadiscos, Simple).
- **Audio**: EQ y Bass Boost PCM, MatchMix, HRTF binaural, ReplayGain, crossfade, ruta Hi-Res.
- **Nube opcional** (gratis, sin servidor): inicia sesión con Google y tus canciones van a la carpeta `MiApp_Musica` de tu Drive, con el permiso mínimo `drive.file` (la app solo ve lo que ella misma crea).
- **Respaldo en la nube**: exporta e importa tus listas, favoritos y ajustes (se sobrescribe el mismo archivo).
- **Compartir toda tu nube por enlace**: otra persona pega el enlace y descarga las canciones, sin iniciar sesión.
- **Personalización**: mantén presionado el reproductor para elegir el estilo, y arrastra los controles para colocarlos donde quieras.
- Funciona **sin iniciar sesión**; la sesión solo se necesita para subir a la nube.

## Compilar

Requisitos: JDK 17, Android SDK (compileSdk 35). No hace falta Android Studio.

```bash
./gradlew :app:assembleDebug        # APK de depuracion
./gradlew :app:testDebugUnitTest    # pruebas
```

### APK release firmado

1. Copia `app/key.properties.example` a `app/key.properties` y pon **tu propia llave** (`.jks`). No se incluye ninguna llave en este repositorio.
2. `./gradlew :app:assembleRelease`

Sin `key.properties`, el release sale **sin firmar** a propósito.

### Inicio de sesión con Google (opcional)

El login con Google necesita tu propio proyecto de Google Cloud, porque la huella SHA-1 y el paquete deben ser los de **tu** APK:

1. Crea un proyecto en [Google Cloud Console](https://console.cloud.google.com), habilita **Google Drive API** y configura la pantalla de consentimiento (Externo; añade tu correo en *Usuarios de prueba* mientras esté en modo Prueba).
2. Crea un **cliente OAuth tipo Android**: paquete `com.retum.music` (o el tuyo) y la **SHA-1 de tu llave** (`keytool -list -v -keystore tu.jks`).
3. Crea un **cliente OAuth tipo Aplicación web** y copia su ID.
4. Pégalo en `app/src/main/res/values/cloud_config.xml` (`google_web_client_id`). Es un identificador público, no un secreto. **No pongas el secreto del cliente (`GOCSPX-...`) en el código.**

Sin esto, la app funciona igual, pero sin nube.

## Notas técnicas

Versión actual: 1.32.57. Incluye una ruta PCM de alta resolución para fuentes enteras de 24/32 bits, con expansión interna a Float32 para los DSP, y solicita salida float de Media3 cuando la ruta Android lo permite. El objetivo de compatibilidad de origen es hasta 10.000 kbps; RMusic no impone un límite artificial al bitrate. La salida real sigue dependiendo del decodificador, Android y el DAC conectado.

La calidad de audio se selecciona automáticamente: Bit-perfect solo cuando Android 14+ y un DAC USB anuncian y confirman el formato PCM exacto; en caso contrario, Hi-Res sigue por la ruta PCM de RMusic. AAC/MP3/Opus usan decodificación estándar de buena calidad, sin fingir que son lossless ni forzar sobremuestreo. Consulta `CHANGELOG_1.32.56.md` y `BIT_PERFECT_AUTO_1.32.56.md` para sus condiciones y límites.

Se mantienen la biblioteca local, Media3, MatchMix, EQ/Bass Boost PCM, Apple Motion Artwork, los diseños RMusic 1/RMusic 2 y los controles existentes.

## Licencia

RMusic es software libre bajo la **GNU General Public License v3.0** (ver [LICENSE](LICENSE)).

Puedes usarlo, estudiarlo, modificarlo y redistribuirlo, pero **cualquier versión modificada o derivada que distribuyas debe publicarse también bajo GPL-3.0, con su código fuente**. Eso impide que alguien tome este código y lo convierta en una app cerrada.

Los avisos de componentes de terceros están en [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Contribuir

Los issues y pull requests son bienvenidos. Al enviar código aceptas que se publique bajo GPL-3.0.
