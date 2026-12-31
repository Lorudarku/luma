#!/usr/bin/env bash
# Ejecuta la batería del asistente en el teléfono conectado y descarga el informe.
#
# Usa la app de validación (dev.okami.luma.validation, datos ficticios): nunca toca la Luma real.
#
#   tools/run_assistant_eval.sh                       # modelo que ya tiene instalada la app de validación
#   tools/run_assistant_eval.sh --model ~/modelos/LFM2.5-1.2B-Instruct.litertlm --name lfm2.5-1.2b
#   tools/run_assistant_eval.sh --backend cpu --cases gasto,borrar-varios
#   tools/run_assistant_eval.sh --skip-build          # no recompila ni reinstala
#   --set tuning|variety|holdout|new|all  batería (por defecto), solo sus frases variadas, las
#                           reservadas, variadas y reservadas, o todas
#   --language es|en        frases, instrucciones y reglas en español (por defecto) o en inglés
#   --thinking true|false   pide o quita el razonamiento previo del modelo
#   --fresh-engine          un motor nuevo por caso (modelos LFM en LiteRT-LM < 0.20)
#   --no-stats              no pide medidas al runtime
#   --max-tokens N          tamaño del contexto del motor
#   --constrained           decodificación restringida del runtime
#   --sampler greedy|model|lowtemp
#   --only-tools a,b        diagnóstico: solo esas herramientas en el prompt
#
# Pasos: 1) compila e instala la app demo y su APK de pruebas; 2) si se da --model, lo copia a la
# carpeta externa privada de la app (solo si cambió); 3) lanza AssistantEvalRunner con am instrument
# mostrando el progreso; 4) descarga la carpeta del informe a build/assistant-eval/.
set -euo pipefail

PKG=dev.okami.luma.validation
RUNNER=androidx.test.runner.AndroidJUnitRunner
TEST_CLASS=dev.okami.luma.assistant.eval.AssistantEvalRunner
REMOTE_BASE=/storage/emulated/0/Android/data/$PKG/files

ADB=${ADB:-$(command -v adb || echo "$HOME/Android/Sdk/platform-tools/adb")}
MODEL="" NAME="" BACKEND="auto" CASES="" BUILD=1 EXTRA=()

while [[ $# -gt 0 ]]; do
  case "$1" in
    --model) MODEL="$2"; shift 2 ;;
    --name) NAME="$2"; shift 2 ;;
    --backend) BACKEND="$2"; shift 2 ;;
    --cases) CASES="$2"; shift 2 ;;
    --set) EXTRA+=(-e set "$2"); shift 2 ;;
    --language) EXTRA+=(-e language "$2"); shift 2 ;;
    --skip-build) BUILD=0; shift ;;
    --thinking) EXTRA+=(-e thinking "$2"); shift 2 ;;
    --fresh-engine) EXTRA+=(-e freshEngine true); shift ;;
    --no-stats) EXTRA+=(-e stats false); shift ;;
    --max-tokens) EXTRA+=(-e maxTokens "$2"); shift 2 ;;
    --constrained) EXTRA+=(-e constrained true); shift ;;
    --sampler) EXTRA+=(-e sampler "$2"); shift 2 ;;
    --only-tools) EXTRA+=(-e onlyTools "$2"); shift 2 ;;
    -h|--help) sed -n '2,24p' "$0"; exit 0 ;;
    *) echo "Argumento desconocido: $1" >&2; exit 2 ;;
  esac
done

cd "$(dirname "$0")/.."
"$ADB" get-state >/dev/null || { echo "No hay ningún teléfono conectado por adb." >&2; exit 1; }

# 1. La variante demo comparte identificador con las pruebas instrumentadas de validación.
if [[ $BUILD -eq 1 ]]; then
  ./gradlew -q -Pluma.demo=true installDebug installDebugAndroidTest
fi

# 2. Un modelo distinto del instalado se copia a la carpeta de la app; se omite si ya está igual.
ARGS=(-e runAssistantEval true -e backend "$BACKEND" -e class "$TEST_CLASS")
if [[ -n "$MODEL" ]]; then
  [[ -f "$MODEL" ]] || { echo "No existe $MODEL" >&2; exit 1; }
  REMOTE_MODEL="$REMOTE_BASE/models/$(basename "$MODEL")"
  LOCAL_SIZE=$(stat -c %s "$MODEL")
  REMOTE_SIZE=$("$ADB" shell "stat -c %s '$REMOTE_MODEL' 2>/dev/null" | tr -d '\r' || true)
  if [[ "$LOCAL_SIZE" != "$REMOTE_SIZE" ]]; then
    "$ADB" shell mkdir -p "$REMOTE_BASE/models"
    echo "Copiando $(basename "$MODEL") al teléfono…"
    "$ADB" push "$MODEL" "$REMOTE_MODEL"
  fi
  ARGS+=(-e modelPath "$REMOTE_MODEL")
  [[ -n "$NAME" ]] || NAME=$(basename "$MODEL" .litertlm)
fi
[[ -n "$NAME" ]] && ARGS+=(-e modelName "${NAME// /_}")
[[ -n "$CASES" ]] && ARGS+=(-e cases "$CASES")
ARGS+=("${EXTRA[@]}")

# 3. Se cierra la app para que el modelo no esté cargado dos veces en memoria.
"$ADB" shell am force-stop "$PKG"
echo "Ejecutando la batería (varios minutos)…"
OUTPUT=$("$ADB" shell am instrument -w "${ARGS[@]}" "$PKG.test/$RUNNER" | tee /dev/stderr)
if grep -q -E "FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed" <<<"$OUTPUT"; then
  echo "La ejecución falló; revisa la salida anterior." >&2
  exit 1
fi

# 4. La carpeta más reciente es la de esta ejecución.
LATEST=$("$ADB" shell ls -t "$REMOTE_BASE/assistant-eval" | tr -d '\r' | head -n 1)
mkdir -p build/assistant-eval
"$ADB" pull "$REMOTE_BASE/assistant-eval/$LATEST" build/assistant-eval/ >/dev/null
echo
echo "Informe: build/assistant-eval/$LATEST/report.md"
sed -n '/^## Resultado/,/^## Por funcionalidad/p' "build/assistant-eval/$LATEST/report.md" | head -n -1
