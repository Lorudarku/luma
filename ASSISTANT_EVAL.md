# Batería de evaluación del asistente

Mide cómo interpreta un modelo local las peticiones del asistente de Luma y cuánto tarda, para
comparar modelos (Gemma 4 E2B, LFM y otros) con las mismas frases y en el mismo teléfono.

## Qué contiene

- `app/src/assistantEval/java/.../assistant/eval/`: código compartido por los tests JVM y los
  instrumentados. Nunca entra en la app.
  - `EvalCases.kt`: 62 frases en español con la llamada a herramienta que daría un modelo perfecto.
    Cubre gastos, ingresos, varios movimientos, fechas relativas, mensuales, borrar mensuales,
    editar, borrar uno, borrar varios, crear y borrar categorías, ajustar saldo, preguntar por lo guardado, límites por
    categoría y pedir datos que faltan. La fecha es fija (lunes 14/12/2026) y el catálogo es el predeterminado.
  - `EvalHoldoutCases.kt`: 50 frases reservadas, escritas antes de cambiar nada. No se usan para
    afinar: miden si una mejora vale también para frases que nadie ha mirado. Si una falla, no se
    añade una regla para ella; cuando se quiera usarla para afinar, se pasa a `EvalCases.kt` y se
    escribe otra.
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
categoría de serie. Las reglas deben valer para cualquier frase: no se añaden palabras solo para que
pase un caso.

Con `LUMA_EVAL_REPLAY=ruta/results.json ./gradlew testDebugUnitTest --tests '*EvalReplayTest*' --rerun -i` se
vuelven a puntuar respuestas ya grabadas con las reglas actuales, sin teléfono.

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

Opciones: `--set tuning|holdout|all` (batería, frases reservadas o las dos), `--backend auto|gpu|cpu`, `--cases gasto,borrar-varios` (identificadores o prefijos),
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
