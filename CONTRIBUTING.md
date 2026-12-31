# Contribuir a Luma

Prioriza privacidad, exactitud financiera y cambios pequeños. Consulta [AGENTS.md](AGENTS.md) para las convenciones del proyecto y [README.md](README.md) para compilarlo.

## Cambios

- Describe el comportamiento, el motivo y cómo se ha comprobado.
- Usa solo datos ficticios. No incluyas credenciales, bases, copias, volcados, rutas del equipo ni identificadores del dispositivo.
- Representa importes y cálculos con enteros exactos/decimales exactos; añade regresiones para lógica financiera y errores corregidos.
- Conserva los esquemas Room anteriores y añade migraciones explícitas.
- Documenta propósito, entradas y efectos de funciones modificadas. Evita refactorizaciones ajenas al cambio.
- Justifica dependencias y cambios de versiones por separado. No añadas red, telemetría ni servicios externos al producto sin una decisión explícita de privacidad.

Antes del primer commit, revisa el nombre y el correo que Git usará como autor: los commits públicos incluyen esos metadatos. Usa una identidad y un correo destinados al proyecto si quieres mantener privados los personales. El scanner de archivos no sustituye esa revisión.

Antes de proponer un cambio:

```bash
python3 tools/check_public_files.py
python3 -m unittest discover -s tools -p 'test_*.py'
./gradlew test lint assembleDebug assembleDebugAndroidTest
```

Si afecta a consultas, migraciones, cifrado o UI, ejecuta además instrumentación sobre un emulador o el identificador `dev.okami.luma.validation`, con autorización del dispositivo. Indica exactamente qué pruebas no se pudieron ejecutar.

## Textos e idiomas

Todo lo que se lee en Luma está en un archivo por idioma, con las mismas secciones y el mismo orden:

- `app/src/main/res/values/strings.xml`: inglés. Es también lo que ve quien tiene el móvil en un idioma sin traducir.
- `app/src/main/res/values-es/strings.xml`: español.

**Cambiar un texto.** Busca la frase en el archivo de su idioma y cámbiala. Conserva los huecos (`%1$s`, `%2$d`…), que Luma rellena con importes, fechas o nombres; pueden ir en otro orden si la frase lo pide. Los apóstrofos rectos se escriben `\'`.

**Añadir un texto.** Ponlo con el mismo nombre en todos los idiomas y úsalo con `stringResource`. No escribas frases en el código. Si no se traduce (un nombre propio), va solo en `values/`, con `translatable="false"`.

**Añadir un idioma.** Por ejemplo, el francés:

1. Copia `values/strings.xml` a una carpeta nueva `values-fr/` y borra de la copia las entradas con `translatable="false"`. Con región sería `values-pt-rBR/`.
2. Pon `fr` en `language_tag` (`pt-BR` con región), elige en `date_pattern` cómo se escribe una fecha completa y traduce el resto.
3. Ejecuta `./gradlew lint`: falla si queda algún texto sin traducir, si sobra alguno o si una frase pierde un hueco. También revisa que los plurales sean los de ese idioma. En español avisa, sin fallar, de que no está la forma `many`: solo se usa a partir de un millón y Android pone `other` en su lugar.

No hay que registrar el idioma en ningún otro sitio: Gradle lo encuentra por la carpeta, y Android 13 o posterior lo ofrece en los ajustes del móvil, en el idioma de la aplicación. Los separadores de los importes y del CSV dependen del idioma y la región que Android da a Luma, no de la traducción.

Hay dos cosas que no se traducen solas. Las categorías de serie se crean una vez, en el idioma que tenga Luma en ese momento, y desde entonces son datos del usuario. Y el asistente entiende español e inglés; en cualquier otro idioma habla inglés, así que las frases de ejemplo (`assistant_example_…` y `welcome_sample_phrase`) se dejan en inglés hasta que tenga sus reglas.

Para que el asistente entienda otro idioma hay que añadirlo a `AssistantLanguage`, con cuatro cosas: su vocabulario (una implementación de `LanguageWords`, como `EnglishWords.kt`), las instrucciones y herramientas que recibe el modelo (como `EnglishTools.kt`), la petición de transcripción de voz en `LiteRtAssistantEngine` y una batería de frases propia, escrita antes que las reglas. `ASSISTANT_EVAL.md` explica cómo medirlo.

## Seguridad

No publiques detalles explotables ni datos reales en un issue. El titular no ha definido todavía contacto privado; cuando se cree el repositorio, debe habilitar **Private vulnerability reporting** en su pestaña Security antes de distribuir binarios públicamente. No se afirma que ese canal ya exista.

## Licencia

Las contribuciones de código y recursos propios se ofrecen bajo GPL-3.0-only, salvo un componente identificado expresamente con otra licencia compatible. Conserva avisos y atribuciones de terceros. No incluyas material sin permiso de distribución.
