# Dependencias de la ampliación

| Componente | Motivo | Licencia y conectividad |
| --- | --- | --- |
| SQLCipher Android Community 4.18.0 | Room/SQLite estándar no cifran páginas; evita criptografía propia por campo y protege índices, reglas y preferencias | BSD-3-Clause; procesamiento local, sin envío financiero. Avisos incluidos en `app/src/main/assets/SQLCIPHER-LICENSE.txt` |
| AndroidX Biometric 1.1.0 | Diálogo de autenticación del sistema compatible con API antiguas | Apache-2.0; local |
| AndroidX Fragment 1.8.9 | Compatibilidad de Biometric/FragmentActivity con Activity Result; la versión transitiva 1.2 no era suficiente | Apache-2.0; local |
| LiteRT-LM Android 0.16.1 (Google AI Edge) | Ejecuta en el teléfono el modelo del asistente (Gemma 4 E2B, formato `.litertlm`) con llamadas a herramientas y audio. Android no ofrece un runtime de LLM local con herramientas; MediaPipe LLM Inference está en desuso en favor de LiteRT-LM. Es la última versión compatible con Kotlin 2.2 (0.17+ exige Kotlin 2.3, que sería una actualización de toolchain aparte). Trae Gson 2.13.2, Error Prone annotations 2.41.0 y kotlin-reflect 2.2.21 | Apache-2.0; procesamiento local. El runtime no hace peticiones de red; la única conexión de Luma es la descarga del modelo (abajo). Avisos nativos en `app/src/main/assets/LITERTLM-THIRD-PARTY-NOTICES.txt` |
| AndroidX Paging 3.5.1 y Room Paging 2.8.4 | Lista paginada con invalidación consistente y carga fuera de UI | Apache-2.0; local |

LiteRT-LM solo incluye su librería nativa para `arm64-v8a` y `x86_64`; en un proceso de 32 bits Luma no ofrece el asistente (`isAssistantSupported`).

El modelo Gemma 4 E2B (Apache-2.0, `litert-community/gemma-4-E2B-it-litert-lm`, 2,6 GB) no cabe en el APK: Luma lo descarga al abrirse (permiso `INTERNET`, aprobado por el titular el 14 de diciembre de 2026) con `HttpURLConnection` y un servicio en primer plano, sin bibliotecas nuevas. La URL fija la revisión `0cf3bf1b…` del repositorio y se comprueban tamaño y SHA-256 antes de instalarlo; la descarga es reanudable, por defecto solo con Wi-Fi, y no envía datos del usuario. En Ajustes se puede elegir en su lugar LFM3 1.7B de Liquid AI (LFM Open License v1.0, `litert-community/LFM3-1.7B-LiteRT`, revisión `d2669d42…`, 1,4 GB, solo texto), descargado del mismo modo y con su propia huella; al cambiar se borra el anterior. LFM3 escribe sus llamadas como texto XML, que lee `TextToolCallParser`. También se puede importar el archivo a mano. No se usa ML Kit para la voz: el propio modelo transcribe el audio, lo que evita otra dependencia de Google Play services y sus registros de uso.

No se introduce biblioteca de gráficos, navegación ni emojis: Canvas y Material 3 cubren la interacción solicitada. No se han actualizado AGP, Gradle, SDK, Kotlin ni Compose como parte incidental.

Fuentes: [SQLCipher Android](https://github.com/sqlcipher/sqlcipher-android/tree/v4.18.0), [Biometric](https://developer.android.com/jetpack/androidx/releases/biometric), [Fragment](https://developer.android.com/jetpack/androidx/releases/fragment#1.8.9), [Paging](https://developer.android.com/jetpack/androidx/releases/paging), [licencia AndroidX](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt).

Antes de cada distribución, revisar el grafo de dependencias resuelto y los avisos de componentes nativos transitivos del binario distribuido. Esta selección no sustituye una revisión periódica de vulnerabilidades ni una auditoría de la app.

## Inventario y verificación (8 de octubre de 2026)

El [inventario resuelto de runtime](RUNTIME_DEPENDENCIES.md) incluye versiones efectivas y licencias. El APK/AAB incorpora los textos GPLv3 de Luma, Apache-2.0, los avisos BSD de SQLCipher y la opción de dominio público de LibTomCrypt, cuyo commit nativo se fija en el aviso. Esto no equivale a un análisis independiente de toda la cadena nativa.

`gradle/verification-metadata.xml` fija SHA-256 de los artefactos usados por compilación y tests. La primera generación parte de los artefactos ya resueltos: detecta sustituciones posteriores, pero no acredita retrospectivamente su procedencia. Revisar cualquier nuevo hash antes de incorporarlo. Wrapper y scripts se regeneraron con la misma versión 9.5.0; su JAR y la distribución coinciden con los checksums oficiales. No se actualizó el toolchain.

Room Testing 2.8.4 necesita Kotlin Serialization 1.8.1, pero las pruebas instrumentadas usan el core que lleva la app instalada (1.7.3) y fallaban con `AbstractMethodError`. Se fijan core y JSON 1.8.1 exclusivamente en la variante debug; el runtime de producción sigue en 1.7.3.

CI usa acciones fijadas por commit, permisos de lectura y caché básica; no publica build scans, grafos de dependencias ni informes financieros. Las tareas de CI ejecutan pruebas sintéticas. El workflow debe comprobarse una vez exista el repositorio remoto.
