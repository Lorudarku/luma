# Seguimiento: exploración financiera y seguridad

Última revisión: 9 de octubre de 2026. Objetivo: código público auditable y futura publicación en Google Play.

## Implementación presente

- [x] Room v4, SQLCipher y migraciones explícitas 1→2→3→4, sin borrado destructivo.
- [x] Sobre Keystore y autenticación del sistema; hardware preferente pero opcional por compatibilidad. El aviso se abre solo una vez por entrada (24 de diciembre de 2026): comprobado en un teléfono con Android 14 que sale al abrir y al volver, que cancelarlo o recrear la pantalla no lo repite y que las copias siguen funcionando; falta completarlo con una huella real.
- [x] Conversión conservadora de SQLite heredado y recuperación en slot separado con nueva clave.
- [x] Promoción reconciliada con el puntero: cancelar no destruye un slot activo o incierto; retirada posterior al commit.
- [x] Bloqueo de sesión, limpieza de ViewModels, ocultación de overlays (capturas permitidas), exclusión de backups y borrado local confirmado.
- [x] Copias cifradas manuales; esquema validado antes del contenido, tipos estrictos, límites y cancelación nativa.
- [x] Verificación y restauración con confirmación; propietario de sesión que conserva operaciones al rotar y limpia al bloquear.
- [x] Mensualidades por regla/mes, omisiones preservadas y guardado/generación atómicos con reintentos estables.
- [x] Conversión a ingreso sin vínculo recurrente; migración/restore de vínculos antiguos sin alterar importes.
- [x] Importes exactos en cálculo, parsing y visualización; escalas comunes y fechas desde 1900.
- [x] Calendario sin registro de fechas ni savers internos en SavedState.
- [x] Filtros compartidos y guardados cifrados, páginas con saldo histórico y resúmenes sobre todos los resultados.
- [x] Repositorio del explorador sin entidades Room/JSON en UI y manejo recuperable de páginas inválidas.
- [x] Consulta de saldo con ventana SQLite, antes de aplicar los filtros; detección de overflow.
- [x] Comparaciones exactas sin mezclar monedas, curvas con ejes/gestos y tablas alternativas con acciones por intervalo.
- [x] Regresiones añadidas para finanzas, reintentos, promoción, migraciones, copias malformadas, UI paginada y propietario de sesión.
- [x] GPLv3, documentación, exclusiones de archivos privados, scanner local/CI, inventario y avisos de terceros.
- [x] Wrapper 9.5.0 coherente y verificación SHA-256 de dependencias, sin actualizar el toolchain.
- [x] Asistente local (14 de diciembre de 2026): Gemma 4 E2B con LiteRT-LM 0.16.1, chat por texto y notas de voz, tarjeta editable con confirmación y deshacer para añadir varios movimientos, crear gastos mensuales, corregir y borrar. Probado en un Xiaomi (Android 14, GPU) con la variante demo: carga del modelo en unos 4 s y respuestas en 4–8 s. El titular probó la voz con habla real. Herramienta de ajuste de saldo: el modelo solo da el saldo real y Luma calcula la diferencia. Gastos e ingresos mensuales (Room v5 con migración 4→5 y copias v3–v5 compatibles) y borrado de una regla con o sin sus movimientos, también desde el asistente; la migración se comprobó al actualizar la app demo en el Xiaomi y tiene test instrumentado, pendiente de ejecutar. Descarga automática del modelo al abrir la app (Wi-Fi, reanudable, SHA-256), probada en el Xiaomi con datos borrados: 2,6 GB en menos de un minuto, reanudación tras forzar el cierre y carga del asistente al terminar.
- [x] Elegir modelo en Ajustes (14 de diciembre de 2026): Gemma 4 E2B (texto y voz) o LFM3 1.7B (solo texto, sin micrófono); al cambiar se borra el anterior y se descarga el nuevo con URL, tamaño y SHA-256 fijados. Probado en el Xiaomi: cambio a LFM3 con descarga de 1,4 GB desde la app y un gasto apuntado, y vuelta a Gemma (2,6 GB) con la voz de nuevo.
- [x] Guía de descarga del asistente (16 de diciembre de 2026): se abre la primera vez sin modelo, y desde el asistente y Ajustes; explica el asistente, pide activar internet durante la descarga (detecta la red y comprueba que llega al servidor), deja elegir uno o los dos modelos, muestra la cola y termina recordando que se puede volver a quitar internet. Sobrevive a ir a Ajustes de Android y volver. Probado en el Xiaomi (descarga de los dos y cambio entre ellos); no se pudo simular en el móvil un bloqueo de red por app, porque el cortafuegos de adb no corta a Luma en MIUI.
- [x] Batería de evaluación del asistente (14 de diciembre de 2026): 43 frases con su acción esperada, puntuación exacto/parcial/fallo con el mismo parser de la app, latencias de carga, respuesta y primer token, e informe Markdown/JSON/CSV que se descarga por adb. Ver `ASSISTANT_EVAL.md`. Ejecutada en el Xiaomi con Gemma 4 E2B y LFM3 1.7B, en GPU y CPU.
- [x] Arreglo de Gemma en GPU (16 de diciembre de 2026): con más de unos 2.048 tokens de contexto el modelo corrompía números y fechas en GPU (11/43 en la batería; también en la app). Instrucciones y herramientas acortadas a ~1.380 tokens y el motor empieza un tema nuevo antes de acercarse al límite (`GPU_SAFE_CONTEXT_TOKENS`). Resultado en el Xiaomi: 31/43 exactos en GPU con respuesta p50 de 3,4 s (antes 11/43); CPU 32/43. Queda un caso residual en GPU («Café 1,80 y tostada 2,50» da un importe erróneo) que la tarjeta resalta. Pendiente: probarlo en más teléfonos.
- [x] Asistente en CPU cuando la GPU no responde (24 de diciembre de 2026): hay dispositivos en los que la GPU carga el modelo y después falla en cada respuesta (en el emulador, por falta de OpenCL). El motor pasa entonces a CPU, repite la petición una vez y, si la CPU responde, Luma empieza en CPU hasta que se cierra el proceso (`CpuFallback.kt`). Probado en un emulador con Android 17: Gemma 4 E2B y LFM3 1.7B proponen el gasto escrito y la transcripción termina sin error. En el Xiaomi (Android 14), donde la GPU sí responde, Gemma sigue en GPU con la misma respuesta p50 (4,7–4,9 s; antes 4,8–5,6 s) y los mismos aciertos. Pendiente: verlo en un teléfono real sin OpenCL.
- [x] Preguntas al asistente, recordatorio diario y exportación a CSV (21 de diciembre de 2026): el modelo solo dice qué dato se pide (`consultar`); el periodo sale de reglas fijas sobre el texto del usuario y la cifra la calcula Luma con enteros exactos, por moneda. Recordatorio local con alarma inexacta, desactivado por defecto. CSV sin cifrar con aviso previo, `;` y coma decimal, gastos en negativo.
- [x] Límites por categoría y propuesta de gastos mensuales (21 de diciembre de 2026): Room v6 con migración 5→6 y copias v3–v6 compatibles. Inicio dice cuánto queda este mes en cada categoría con límite. Los gastos repetidos se detectan con reglas fijas; aceptarlos marca como tratados los meses ya apuntados, así que no duplica ni modifica movimientos. Probado en el Xiaomi con la variante demo: actualización de una base v5 con datos, poner límites, y cambiar, aceptar y descartar propuestas; tests instrumentados de migración, repositorio y copias en verde.
- [x] Revisión previa a fusionar en `main` (22 de diciembre de 2026): las copias cifradas ya aceptan reglas mensuales que empiezan más adelante; deshacer un borrado o volver a marcar un movimiento como mensual no deja referencias rotas ni choca con cargos anteriores; el asistente no borra nada si no entiende el importe; el CSV sale de una instantánea única. Pasan los tests unitarios y, en el Xiaomi, los 32 instrumentados de datos, copias, cifrado, migraciones y CSV y los 8 de interfaz. El cuelgue de `CategoriesScreenTest` era de MIUI, que deniega a un proceso en segundo plano abrir la actividad del test; abriéndola desde adb pasa.
- [x] Límites por categoría desde el asistente y comprobación de cada respuesta (22 de diciembre de 2026): se ponen, cambian, quitan y consultan por voz o texto, con tarjeta editable, confirmación y deshacer («súbelo a 300» sigue hablando del mismo límite). `RequestRefiner` contrasta lo que propone el modelo con las palabras del usuario; si falta el importe, pregunta. Medido en el Xiaomi con 62 frases y otras 50 reservadas: Gemma 4 pasa de 47 a 62 y de 34 a 48 exactas, y LFM3 de 29 a 61 y de 20 a 44 (ver `ASSISTANT_EVAL.md`). Tarjeta y recorrido completo (poner, «súbelo a 300», preguntar y quitar) comprobados en el Xiaomi el 23 de diciembre de 2026.
- [x] Frases variadas en la batería y errores por gravedad (23 de diciembre de 2026): 136 frases nuevas (112 de ajuste y 24 reservadas) con cosas que no hay que apuntar, datos que faltan, habla real, categorías dudosas, importes calculados y conversación seguida. A raíz de ellas Luma lee precios dichos en voz alta, reparte y multiplica importes, no apunta intenciones ni gastos ajenos y entiende «no, eran 15» sobre la última tarjeta. En el Xiaomi, con 24 frases sin ver, Gemma acierta 16 y comete 4 errores graves (13 y 7 con las reglas anteriores): los 4 son frases con una cifra que no cuentan un gasto («han subido la gasolina a 1,70»). Las correcciones sobre la tarjeta y sobre un movimiento guardado se probaron en la app. Ver `ASSISTANT_EVAL.md`.
- [x] Una cifra sola no es un movimiento (23 de diciembre de 2026): Luma no propone nada si el verbo habla de ofertas, precios, dinero ajeno o planes y el usuario no dice que pagó o cobró. Con 30 frases sin ver en el Xiaomi, Gemma acierta 28 con 1 error grave (antes 17 y 12) y LFM3, 26 con 2 (antes 15 y 13). Ver `ASSISTANT_EVAL.md`.
- [x] Copias sin archivos vacíos (24 de diciembre de 2026): Luma pide la contraseña y cifra la copia antes de elegir dónde guardarla. Antes el selector creaba primero el archivo y, si no se seguía con la contraseña, quedaba uno de 0 bytes que parecía una copia. El nombre propuesto lleva la fecha. Probado en el Xiaomi con la variante demo: tests instrumentados de copias, sesión y pantalla, y el recorrido de crear, cancelar el selector y restaurar con las mismas cifras. El selector de Android puede mostrar «0 B» para una copia completa, así que Luma no se fía de ese tamaño.
- [x] Asistente solo en 64 bits (24 de diciembre de 2026): LiteRT-LM no trae librería nativa para 32 bits, así que en esos móviles Luma no abre la guía de descarga ni muestra el asistente en Inicio y Ajustes; el resto funciona igual. Probado en el Xiaomi instalando la app como proceso de 32 bits y con el código optimizado por R8: abre la misma base y no ofrece el asistente; en 64 bits el modelo responde también con R8.
- [x] Guía de inicio y modelo recomendado (25 de diciembre de 2026): la primera vez, antes de la huella, cinco páginas explican qué hace Luma, cómo se apunta, el asistente opcional, la privacidad de los datos (solo en el móvil, internet solo para el asistente, salen solo si el usuario los exporta) y su seguridad (cifrado, huella o bloqueo y copias a cargo del usuario). En móviles de 32 bits no se menciona el asistente; sin bloqueo de pantalla se pide ponerlo en vez de fallar al entrar; quien ya tiene datos no la ve al actualizar. La descarga del asistente solo se abre si se pide ahí. Inicio vacío propone apuntar el dinero que ya se tiene. Gemma 4 E2B lleva la etiqueta «Recomendado» en la guía de descarga y en Ajustes: acierta 265 de las 278 frases de la batería, frente a 251 de LFM3. Probado en el emulador con Android 17: tests de la guía, entrada con huella simulada y con PIN, móvil sin bloqueo, actualización con datos, tema oscuro, texto ampliado y horizontal.
- [x] Aviso al restaurar una copia (31 de diciembre de 2026): restaurar bloquea Luma, y antes no se decía si había ido bien. La pantalla de bloqueo dice ahora «Copia restaurada» hasta que se abre Luma o se empieza otra restauración; un fallo se muestra antes que ese aviso. Probado en el emulador (Android 17) con huella simulada: restauración completa, giro y bloqueo siguiente. Pasan los 275 tests unitarios y los 55 instrumentados.
- [x] Texto legible en las páginas de Ajustes y el asistente (31 de diciembre de 2026): «Seguridad y copias», la exportación a CSV y el asistente no tenían una superficie propia, así que parte de su texto salía negro y, en la primera, el fondo era el de Android y no el de Luma. Ahora el marco común de Ajustes y el asistente dan el fondo y el color de texto del tema. Comprobado en el emulador con Android 17 en las cuatro combinaciones de tema claro y oscuro del móvil y de Luma, con los 54 tests instrumentados en verde.
- [x] Luma en inglés (31 de diciembre de 2026): un archivo de textos por idioma, inglés por defecto y español, con todo lo que estaba escrito en el código (categorías de serie, cabeceras del CSV, licencias, ajuste de saldo). Las fechas siguen el idioma y los separadores de importes y del CSV, la región. Android 13 o posterior deja elegir el idioma de Luma en sus ajustes. Lint falla si falta una traducción, sobra o pierde un hueco: comprobado quitándolos a propósito. Los textos en español no han cambiado. Recorrido en inglés en el emulador (Android 17): Inicio, Movimientos, formularios, filtros, Ajustes, guía y asistente. El asistente sigue siendo solo en español: de siete frases en inglés probadas con Gemma, entendió bien dos. Pasan los 278 tests unitarios y los 58 instrumentados, estos con el dispositivo en inglés y en español: ahora buscan los textos por su nombre, no por la frase.

## Verificación reproducible

Usar un JDK completo. El daemon está fijado a Java 25; la compatibilidad del código Java sigue siendo 11.

```bash
./gradlew test lint assembleDebug assembleDebugAndroidTest bundleRelease
python3 tools/check_public_files.py
python3 -m unittest discover -s tools -p 'test_*.py'
```

La ejecución completa desde cero con `--rerun-tasks` ha pasado con **65 tests unitarios** sin fallos, además de lint, APK de debug, APK de tests y AAB release optimizado sin firma de producción. El bundle incorpora GPLv3 y avisos Apache-2.0, SQLCipher/LibTomCrypt. Los esquemas v1–v3 se conservaron byte por byte y se añadió v4. La comprobación estricta posterior también pasó: **0 errores de lint y 20 avisos de versiones disponibles**. Más detalles en [AUDIT_FOLLOWUP.md](AUDIT_FOLLOWUP.md).

El scanner y sus tres tests con datos ficticios pasan. Se comprobó que los archivos privados ignorados no aparezcan como candidatos y que añadirlos forzadamente al índice sea detectado. No hay historial Git válido en este entorno que auditar.

### Instrumentación real: ejecución parcial y bloqueo actual

En el intento inicialmente autorizado, sobre `dev.okami.luma.validation`, se completaron 19 de 32 tests: 14 pasaron y cinco fallaron, antes de que la suite quedara esperando a la interfaz. Los fallos revelaron una incompatibilidad JSON/core en Room Testing y una señal de cancelación nula rechazada por SQLite de plataforma. Ambos se corrigieron; también se añadieron dos pruebas del gestor real de sesión con operaciones de apertura/clave ficticias.

Las **34 pruebas instrumentadas actuales compilan**, pero los dos intentos autorizados de reinstalación posteriores fueron rechazados por Android con `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`, además de errores al retirar el paquete de validación. No se ejecutó la suite corregida completa. No se modificaron restricciones del teléfono ni se usó el identificador que contiene datos reales. Tras el último rechazo no se reintentó.

La consulta SQLCipher real sobre 100.000 filas ficticias pasó en la ejecución parcial, incluidas semántica del saldo con filas ocultas y detección de overflow. Una página de 40 resultados tardó **3.169 ms**; el plan no incluye la subconsulta correlacionada anterior. La consulta aún recorre el histórico por carga: falta medir otros tamaños/dispositivos y optimizar si el uso real lo exige.

Para instrumentación en un teléfono personal:

```bash
./gradlew -Pluma.validation=true connectedDebugAndroidTest
```

El parámetro utiliza `dev.okami.luma.validation`. La instalación/desinstalación del runner afecta solo a ese sandbox. Ante un rechazo, se necesita autorización nueva y aceptación de la instalación en el teléfono antes de reintentar. Volver a compilar sin el parámetro genera la app habitual.

Las verificaciones previas de alineación nativa muestran segmentos ELF `0x4000` en las ocho bibliotecas del AAB y `zipalign -c -P 16 4` correcto en APK debug. Las versiones nativas no cambiaron. Esto no sustituye probar un dispositivo con páginas de 16 KiB ni el APK final derivado del AAB firmado.

## Aceptación pendiente antes de Play

- [ ] Ejecutar la suite instrumentada corregida completa en un dispositivo/emulador autorizado.
- [ ] Prueba interactiva completa de autenticación, recuperación, bloqueo, rotación y copias con datos ficticios.
- [ ] Matriz Android 8/API 30+, TEE/StrongBox, respaldo por software y páginas de 16 KiB.
- [ ] Interrupciones reales de migración/importación/promoción, disco lleno y recuperación entre dispositivos.
- [ ] TalkBack, foco, pantallas pequeñas y texto ampliado sobre los flujos actuales.
- [ ] Medición de paginado/agregados sobre históricos grandes en hardware modesto.
- [ ] Revisión independiente de seguridad y componentes nativos, y validación funcional con R8 en release.
- [ ] Identidad/contacto/URL de privacidad pública y acceso desde la app; canal privado de seguridad.
- [ ] Firma de producción fuera del repositorio, Data Safety, declaración financiera y requisitos de la cuenta de Play.
- [ ] Comprobar el workflow remoto y auditar el índice real y elegir/revisar nombre y correo de autor antes del primer commit público.

La identidad y los contactos se mantienen pendientes por decisión expresa del titular. No interpretar la compilación ni las pruebas parciales como garantías ya verificadas. Ver [seguridad](SECURITY.md), [privacidad](PRIVACY.md) y [correcciones](AUDIT_FOLLOWUP.md).
