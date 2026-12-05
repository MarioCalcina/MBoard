# Mboard

Teclado para Android, privado y 100 % local.

## Características

- **Sin internet**: la app no tiene permisos de red; todo funciona en el teléfono.
- **Sin copia en la nube**: las palabras aprendidas y el historial no se suben a la copia de seguridad de Google (el respaldo manual a archivo sigue disponible en los ajustes).
- **Sin recolección de datos**: la función de recolección de datos de gestos está desactivada.
- **Copias de seguridad cifradas**: la copia manual (*Ajustes → Avanzado → Copia de seguridad y restauración*) se puede proteger con contraseña (AES-256-GCM, clave derivada con PBKDF2-HMAC-SHA256).
- **Escritura por deslizamiento libre**, sin librerías cerradas (ver abajo).
- **Capturas de pantalla en el portapapeles**: opcionalmente, cada captura nueva aparece en el historial del portapapeles (y como sugerencia durante unos minutos), lista para pegar. Se activa en *Ajustes → Preferencias → Añadir capturas de pantalla* y requiere permiso para leer imágenes; solo se lee la captura recién hecha, y la copia queda en el teléfono.
- Diccionarios, temas y distribuciones personalizables, escritura multilingüe, portapapeles, modo a una mano, teclado dividido y teclado numérico.

ID de paquete: `com.mboard.keyboard`. Requiere Android 6.0 o superior.

### Escritura por deslizamiento (gestos)

Mboard incluye su propio reconocedor de gestos, de código libre: compara el trazo con el recorrido de cada palabra del diccionario sobre el teclado. Se activa en *Ajustes → Escritura gestual → Activar escritura gestual*.

Opcionalmente se puede cargar la librería de gestos de Google (cerrada) desde *Ajustes → Avanzado → Cargar la biblioteca de escritura gestual*; si está cargada, se usa en lugar del reconocedor incluido. Al no tener la app permiso de internet, tampoco la librería puede conectarse a la red.

### Distribuciones personalizadas

El formato de las distribuciones de teclado está descrito en [layouts.md](layouts.md).

## Instalar

Descarga el APK de la última versión en la pestaña [*Releases*](https://github.com/MarioCalcina/MBoard/releases). Las versiones de *Releases* se firman siempre con la misma clave, así que se pueden actualizar sin desinstalar (y sin perder palabras aprendidas ni ajustes).

Cada versión indica el **SHA-256** del APK (también como archivo `.sha256`). Para comprobar que el archivo descargado es exactamente el publicado, calcula su huella y compárala: `Get-FileHash Mboard_X.Y-release.apk` en Windows (PowerShell) o `sha256sum Mboard_X.Y-release.apk` en Linux.

## Compilar

- **GitHub Actions**: el workflow *Release APK* compila, firma y publica el APK al subir una etiqueta `v*` (ver abajo). También se puede lanzar a mano desde *Actions* → *Release APK* → *Run workflow*; el APK aparece en *Artifacts*.
- **Android Studio**: abrir la carpeta y ejecutar `./gradlew assembleRelease` (ver abajo cómo firmarlo).
- **Pruebas**: `./gradlew testRunTestsUnitTest` (se ejecutan también en *Actions* con cada push a `main`).

### Publicar una versión

Solo hay que configurarlo una vez:

1. Crea una clave de firma y guárdala en un lugar seguro (si la pierdes, no podrás publicar actualizaciones compatibles):
   ```
   keytool -genkeypair -v -keystore mboard.jks -keyalg RSA -keysize 4096 -validity 10000 -alias mboard
   ```
2. En GitHub: *Settings → Secrets and variables → Actions → New repository secret*, crea:
   - `MBOARD_KEYSTORE_BASE64`: el contenido de `mboard.jks` en base64 (`base64 -w0 mboard.jks` en Linux/Git Bash).
   - `MBOARD_KEYSTORE_PASSWORD`: la contraseña del keystore.
   - `MBOARD_KEY_ALIAS`: `mboard` (o el alias que usaste).
   - `MBOARD_KEY_PASSWORD`: la contraseña de la clave.

Después, cada versión se publica subiendo una etiqueta; el workflow *Release APK* compila, firma y crea la *Release* con el SHA-256 del APK:

```
git tag v4.2
git push origin v4.2
```

El número de versión sale de la etiqueta (`vX.Y` o `vX.Y.Z`), así que no hay que editar `app/build.gradle.kts`. El `versionCode` se calcula como `X*10000 + Y*100 + Z` (por ejemplo, `v4.2` → 40200), de modo que cada versión nueva se instala encima de la anterior. En compilaciones locales se usa la última etiqueta de git.

Para compilar un release firmado en local, define las mismas variables de entorno (`MBOARD_KEYSTORE_FILE` con la ruta al `.jks`, más `MBOARD_KEYSTORE_PASSWORD`, `MBOARD_KEY_ALIAS` y `MBOARD_KEY_PASSWORD`) y ejecuta `./gradlew assembleRelease`. Nunca subas el archivo `.jks` ni las contraseñas al repositorio.

## Licencia

Mboard es software libre bajo la licencia **GNU GPL v3.0** (ver [LICENSE](LICENSE)). Si distribuyes el APK, debes ofrecer también el código fuente.

Mboard es una versión modificada de software libre publicado bajo GPL v3, derivada del [teclado de AOSP](https://android.googlesource.com/platform/packages/inputmethods/LatinIME/) (Apache 2.0, ver [LICENSE-Apache-2.0](LICENSE-Apache-2.0)). Los avisos de copyright y licencia de cada archivo se conservan en el código fuente.
