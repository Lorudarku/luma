# Batería de evaluación del asistente

Mide cómo interpreta un modelo local las peticiones del asistente de Luma y cuánto tarda, para
comparar modelos (Gemma 4 E2B, LFM y otros) con las mismas frases y en el mismo teléfono.

## Qué contiene

- `app/src/assistantEval/java/.../assistant/eval/`: código compartido por los tests JVM y los
  instrumentados. Nunca entra en la app.
  - `EvalCases.kt`: 62 frases básicas en español con la llamada a herramienta que daría un modelo perfecto.
    Cubre gastos, ingresos, varios movimientos, fechas relativas, mensuales, borrar mensuales,
    editar, borrar uno, borrar varios, crear y borrar categorías, ajustar saldo, preguntar por lo guardado, límites por
    categoría y pedir datos que faltan. La fecha es fija (lunes 14/12/2026) y el catálogo es el predeterminado.
  - `EvalVarietyCases.kt`: 136 frases variadas, como las diría cualquiera: cosas que no hay que apuntar
    («casi me compro…»), datos que faltan o son ambiguos, habla real y dictado, categorías dudosas,
    fechas e importes que hay que calcular, y conversación seguida («no, eran 15»).
  - `EvalRetiredHoldoutCases.kt`: 50 frases que estuvieron reservadas y ya se han mirado. Con las dos
    anteriores forman la batería que se puede usar para afinar (248).
  - `EvalHoldoutCases.kt`: 30 frases reservadas, sobre todo con una cifra que no cuenta ningún gasto y otras
    muy parecidas que sí lo cuentan. Se guardaron en git antes que las reglas de la cuarta ronda y sus
    fallos ya se han mirado: antes de afinar otra vez hay que pasarlas a las variadas y escribir otras. No se usan para afinar: miden si una mejora vale también para frases que nadie ha
    mirado. Si una falla, no se añade una regla para ella; cuando se miren sus fallos, se pasan a las
    variadas y se escriben otras.
  - `EvalEnglishCases.kt` y `EvalEnglishHoldoutCases.kt`: la batería en inglés, con 176 frases para afinar y 47
    reservadas, escritas y guardadas en git antes que las reglas en inglés. Usa las categorías de serie en inglés.
  - `EvalScoring.kt`: puntuación. Respuesta y referencia pasan por el mismo `ToolCallParser` que
    usa la app, así que se compara lo que Luma entendería, no el JSON literal.
  - `EvalSummary.kt`: resumen, percentiles e informe Markdown.
- `app/src/androidTest/.../assistant/eval/AssistantEvalRunner.kt`: ejecuta la batería en el
  teléfono. Solo corre con `-e runAssistantEval true`, así que no ralentiza las pruebas normales.
- `tools/run_assistant_eval.sh`: instala, ejecuta y descarga el informe.
- `tools/compare_assistant_evals.py`: compara varias ejecuciones.

## Cómo se puntúa

| Resultado | Significado |
|---|---|
| Exacto | Herramienta correcta y todos los campos evaluados coinciden. |
| Parcial | Herramienta correcta, pero algún campo falla, falta o sobra. |
| Fallo | Otra herramienta, una respuesta inutilizable, un error del motor, o apuntar algo cuando había que preguntar. |

Aparte, cada error de lo que propone Luma se clasifica por el daño que haría si el usuario confirmara la
tarjeta sin fijarse:

| Error | Significado |
|---|---|
| Grave | Dejaría datos falsos o borraría lo que no es: importe, tipo, fecha, día o número de movimientos equivocados, otra acción, buscar otra cosa, o apuntar algo que no había que apuntar. |
| Leve | Categoría, nota o emoji discutibles, un borrado que se queda corto, o que Luma no lo entienda y no proponga nada. |

El objetivo es que no haya errores graves. Las categorías discutibles se corrigen en la tarjeta, así que
no compensa perseguir el 100 % exacto.

En las frases de conversación se mandan antes los mensajes anteriores, sin confirmar ninguna tarjeta, y
solo se puntúa el último. `converse` usa el mismo `ConversationMemory` que la app.

Reglas de los campos: importes como decimales exactos (`12.5` = `12,50`); notas y textos de
búsqueda valen si uno contiene al otro, sin acentos ni mayúsculas; el emoji de una categoría nueva
vale cualquiera salvo el genérico. Cada caso puede marcar campos opcionales, ignorados o valores
alternativos. Un campo que nadie pidió (por ejemplo `buscar_texto` en «borra todos los gastos de
hoy») cuenta como error; una nota extra no. La «precisión por campo» es aciertos entre campos
evaluados.

El informe da dos resultados: **modelo**, la respuesta tal cual, y **Luma**, lo que la app propone
después de contrastarla con la frase (`RequestRefiner`), que es lo que ve el usuario. El primero sirve
para comparar modelos y prompts; el segundo, para saber cuánto acierta el asistente.

### Qué comprueba Luma

`RequestRefiner` lee de la frase, con reglas fijas y sin modelo, los importes, las fechas, los verbos
y las categorías nombradas, y eso manda sobre el modelo, que decide lo demás. No borra nada si no se
ha pedido borrar, no cambia un valor por otro que el usuario no ha dicho y no inventa importes: si
falta, pregunta. `CategoryHints` es una lista corta de palabras corrientes («luz», «farmacia») con su
categoría de serie. También junta los céntimos dichos en voz alta («doce con cincuenta»), calcula precios
por unidad, repartos y descuentos («tres entradas a 9», «60 entre tres», «de 40 con un 25 % de descuento»), pregunta si se duda entre dos importes y no
apunta intenciones, condiciones ni gastos ajenos («casi me compro…», «mi vecino paga…»). Una cifra sola no basta:
si el verbo habla de otra cosa (ofertas, precios, sueldos ajenos, planes) y el usuario no dice que pagó o cobró, no propone nada.
`ConversationMemory` recuerda solo la última tarjeta: «no, eran 15», «fue ayer», «ponlo en ocio» o «y otro
igual» la corrigen, o proponen editar el movimiento si ya se guardó. Las reglas deben valer para cualquier frase: no se añaden palabras solo para que
pase un caso.

El algoritmo es el mismo en todos los idiomas; lo que cambia es el vocabulario (`SpanishWords.kt`, `EnglishWords.kt`)
y las instrucciones y herramientas que recibe el modelo. `AssistantLanguage` lo reúne y lo elige según el idioma de
los textos de Luma, no según el del mensaje.

Con `LUMA_EVAL_REPLAY=ruta/results.json ./gradlew testDebugUnitTest --tests '*EvalReplayTest*' --rerun -i` se
vuelven a puntuar respuestas ya grabadas con las reglas actuales, sin teléfono.

### Resultado del 31 de diciembre de 2026: inglés

Xiaomi, GPU. Exactas / graves; «Luma» es lo que propone la app. Antes, con las instrucciones y las reglas en
español, Gemma entendió bien dos de siete frases en inglés.

| Modelo | Frases | Solo el modelo | Luma |
|---|---|---|---|
| Gemma 4 E2B | Ajuste (176) | 114 / 43 | 174 / 0 |
| Gemma 4 E2B | Reservadas (47) | 29 / 13 | 47 / 0 |
| LFM3 1.7B | Ajuste (50) | 32 / 9 | 49 / 0 |
| LFM3 1.7B | Reservadas (47) | – | 46 / 0 |

La app instalada durante la medida acertó 46 de las 47 reservadas, con un error grave. La cifra de la tabla puntúa las
mismas respuestas con las reglas finales, que incluyen arreglos generales hechos sin mirar qué frase había fallado.
LFM3 tarda unos 22 segundos por frase y solo se midió con 50 de las de ajuste (preguntas, saldo, categorías, fechas,
borrar y corregir). El teléfono se desconectó con 40 reservadas hechas: 39 exactas y un error grave, en la misma frase
que Gemma. Esa y las 7 que faltaban se hicieron con las reglas finales en el emulador, con CPU: 7 exactas y una leve.
Las reservadas las escribió la misma persona que las reglas, así que el resultado es algo optimista.

La plantilla de Gemma no le enseña al modelo los argumentos que se llaman como una palabra de JSON Schema: con `type`
no llegaba a decir si era un gasto o un ingreso, así que en inglés ese argumento se llama `kind`.

Las respuestas grabadas en español se puntúan igual que antes de separar las reglas por idioma.

### Resultado del 23 de diciembre de 2026: frases variadas

Xiaomi, GPU, lo que propone Luma. Las reglas de la primera ronda se escribieron mirando solo las 37 de
ajuste; después se miraron las reservadas y se hizo la segunda ronda, así que la última columna ya no mide
frases nuevas. Las dos rondas se calculan con las mismas respuestas grabadas (`EvalReplayTest`).

| Modelo | Frases | Antes: exactas / graves | Primera ronda | Segunda ronda |
|---|---|---|---|---|
| Gemma 4 E2B | Ajuste (37) | 20 / 12 | 37 / 0 | 71 / 0 de las 74 |
| Gemma 4 E2B | Reservadas (37) | 19 / 13 | 25 / 8 | incluidas arriba |
| LFM3 1.7B | Ajuste (37) | 14 / 12 | 30 / 1 | 58 / 0 de las 74 |
| LFM3 1.7B | Reservadas (37) | 13 / 14 | 17 / 11 | incluidas arriba |

El dato más parecido al uso real es el de las reservadas en la primera ronda. Las 112 frases anteriores no
empeoran: Gemma 110 exactas y ninguna grave; LFM3, 106 y una grave (un borrado buscado entre los mensuales).

Después se midieron en el teléfono frases nuevas, sin haber mirado sus fallos al escribir las reglas. «`main`»
son las mismas respuestas puntuadas con las reglas anteriores a esta rama:

| Modelo | Frases sin ver | Solo el modelo | `main` | Luma |
|---|---|---|---|---|
| Gemma 4 E2B | 38, segunda ronda | 18 / 13 | 17 / 14 | 25 / 9 |
| LFM3 1.7B | 38, segunda ronda | 8 / 17 | 16 / 13 | 23 / 8 |
| Gemma 4 E2B | 24, tercera ronda | 10 / 11 | 13 / 7 | 16 / 4 |

La tercera ronda corrigió los fallos graves de esas 38 (deseos, «40 y pico», descuentos, «ayr»…): con las mismas
respuestas, Gemma queda en 33 / 0 y LFM3 en 31 / 0, pero ya no son frases sin ver. LFM3 no se ha medido con
las 24 últimas.

Los 4 errores graves de las 24 eran frases con una cifra que no cuentan ningún gasto («Mi jefe
gana 4.000 al mes», «Me han ofrecido un curso por 150 euros», «Tendría que ahorrar 200 euros», «Han subido la
gasolina a 1,70»). La cuarta ronda añade una regla por tipos de verbo (`TELLS_NO_MOVEMENT`) y se midió en el
teléfono con 30 frases nuevas: 14 con una cifra que no cuentan un gasto, 12 parecidas que sí y 4 de otros grupos.
«Antes» son las mismas respuestas con las reglas de la tercera ronda:

| Modelo | Solo el modelo | Antes | Cuarta ronda |
|---|---|---|---|
| Gemma 4 E2B | 12 / 16 | 17 / 12 | 28 / 1 |
| LFM3 1.7B | 3 / 18 | 15 / 13 | 26 / 2 |

Las respuestas grabadas de las tandas anteriores no empeoran y siguen sin errores graves.

**Límites conocidos:** con los dos modelos falla «Esa tienda regala 10 euros si te registras»; con LFM3, además, «Mi
madre me hizo un bizum de 30» sale como gasto. No se han añadido reglas para ellas. Luma no guarda nada sin
confirmar. Las muestras son pequeñas y las escribió la misma persona que las reglas, con la idea general de la regla ya
pensada, así que el resultado es algo optimista: las frases reales del usuario valdrían más.

### Resultado del 22 de diciembre de 2026

Xiaomi, GPU, respuestas exactas. «App anterior» es lo que proponía Luma con las correcciones que ya
tenía; «Luma» incluye `RequestRefiner`.

| Modelo | Frases | Modelo, antes | App anterior | Modelo, ahora | Luma, ahora |
|---|---|---|---|---|---|
| Gemma 4 E2B | Batería (62) | 38 | 47 | 44 | 62 |
| Gemma 4 E2B | Reservadas (50) | 30 | 34 | 37 | 48 |
| LFM3 1.7B | Batería (62) | 23 | 29 | 27 | 61 |
| LFM3 1.7B | Reservadas (50) | 18 | 20 | 25 | 44 |

El dato que mejor predice el uso real es el de las reservadas: las reglas se escribieron mirando la
batería. Las reservadas las escribió la misma persona que las reglas, así que también son algo
optimistas. Se consultó su recuento, no sus frases, durante el ajuste; los fallos se miraron al final,
así que para la próxima ronda hay que escribir otras.

Lo que queda son sobre todo categorías que el modelo no acierta y que no están en la lista de palabras
(«detergente», «bolera»); con LFM3, también un tipo equivocado, un borrado buscado entre los mensuales
y una pregunta sin responder. Se propuso borrar o
editar algo distinto de lo pedido en 3 de 112 frases con Gemma y 14 con LFM3 en la app anterior; ahora,
en 0 y 1 (ese borrado buscado entre los mensuales, que no encuentra nada que coincida). Nada se guarda sin
confirmar la tarjeta.

## Métricas

- Carga del modelo (`prepare`).
- Tiempo total de cada respuesta (reloj de pared, tras una respuesta de calentamiento que no cuenta).
- Tiempo al primer token, tokens de entrada y salida, y velocidad de generación, según el propio
  runtime LiteRT-LM (`getBenchmarkInfo`). Otros motores pueden no darlas y salen como «–».

## Ejecutarla

Con el teléfono conectado por adb:

```bash
tools/run_assistant_eval.sh
```

Usa la app de validación (`dev.okami.luma.validation`, datos ficticios) y el modelo que ya tenga
descargado. La primera vez, MIUI puede pedir que confirmes la instalación del APK de pruebas.
Para otro modelo `.litertlm`:

```bash
tools/run_assistant_eval.sh --model ~/Descargas/LFM2.5-1.2B-Instruct.litertlm --name lfm2.5-1.2b
```

Opciones: `--language es|en` (español si no se dice; en inglés, `--set` admite `tuning`, `holdout` y `all`), `--set tuning|variety|holdout|new|all` (batería, solo las variadas, las reservadas, variadas y reservadas, o todas), `--backend auto|gpu|cpu`, `--cases gasto,borrar-varios` (identificadores o prefijos),
`--thinking true|false` (razonamiento previo), `--fresh-engine` (un motor por caso), `--max-tokens N`,
`--no-stats` y `--skip-build`. Para diagnosticar el motor: `--constrained`, `--sampler greedy|model|lowtemp`
y `--only-tools crear_movimientos,…` (acorta el prompt). Para LFM3: `--thinking false --fresh-engine`.
El informe queda en `build/assistant-eval/<fecha>_<modelo>/` con `report.md`,
`results.json` y `results.csv`. Para comparar:

```bash
tools/compare_assistant_evals.py build/assistant-eval/*/
```

## Añadir otros modelos

- Cualquier `.litertlm` con plantilla de herramientas funciona sin cambios de código.
- Un motor distinto (llama.cpp, otro SDK) solo necesita implementar `AssistantEngine`; la batería
  y la puntuación no dependen del runtime.
- Si el runtime no reconoce las llamadas del modelo y este las escribe como texto XML
  (`<tool_call><function=…>`), `TextToolCallParser` las lee; pasan por la misma validación.
- LFM3-1.7B (Liquid AI, octubre de 2026, `LFM3-1.7B_mixed_int4_ekv4096.litertlm` de
  litert-community) está empaquetado para LiteRT-LM 0.18.1, pero carga con nuestra 0.16.1 sin
  codificador de audio. Necesita `--thinking false` (si no, razona antes de responder) y
  `--fresh-engine`: en LiteRT-LM anterior a 0.20 una conversación nueva hereda el estado
  recurrente de la anterior (LiteRT-LM#3165).

## Privacidad

Solo frases y categorías ficticias. El runner no abre la base de datos de Luma, no escribe en
Logcat y guarda el informe en la carpeta externa privada de la app de validación, que se borra al
desinstalarla. Los modelos se copian por USB; la batería no usa la red.
