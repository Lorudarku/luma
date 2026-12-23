#!/usr/bin/env python3
"""Compara varias ejecuciones de la batería del asistente (results.json) en una tabla Markdown.

Uso:
    tools/compare_assistant_evals.py build/assistant-eval/*/
    tools/compare_assistant_evals.py a/results.json b/results.json > comparativa.md

Pasos: 1) lee cada results.json (o la carpeta que lo contiene); 2) tabla general con aciertos,
latencias y velocidad; 3) tabla por funcionalidad; 4) matriz de casos donde los modelos difieren.
Solo usa la biblioteca estándar.
"""
import json
import sys
from pathlib import Path

ICON = {"EXACT": "✅", "PARTIAL": "🟡", "FAIL": "❌"}


def load(path_text):
    """Lee un results.json a partir de su ruta o de la carpeta del informe."""
    path = Path(path_text)
    if path.is_dir():
        path = path / "results.json"
    with path.open(encoding="utf-8") as handle:
        return json.load(handle)


def seconds(ms):
    """Milisegundos a segundos con un decimal, o guion si falta."""
    return "–" if ms is None else f"{ms / 1000:.1f} s"


def label(run):
    """Nombre de columna: modelo y backend."""
    return f"{run['model']} ({run['backend']})"


def overview(runs):
    """Tabla general: una fila por ejecución."""
    lines = [
        "| Modelo | Luma, exactos | Luma, graves | Modelo, exactos | Parciales | Fallos | Precisión campos | Carga | Resp. p50 | Resp. p90 | 1er token p50 | Tokens/s |",
        "|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    for run in runs:
        summary = run["summary"]
        total = summary["total"] or 1
        # Los informes anteriores a las comprobaciones de Luma no traen este dato.
        final = summary.get("understood")
        understood = "–" if final is None else f"{final['exact']}/{summary['total']} ({100 * final['exact'] / total:.0f} %)"
        # La gravedad se añadió después: los informes antiguos tampoco la traen.
        serious = "–" if final is None else final.get("serious", "–")
        latency = summary.get("latencyMs") or {}
        ttft = summary.get("timeToFirstTokenMs") or {}
        tps = summary.get("decodeTokensPerSecond")
        lines.append(
            f"| {label(run)} | {understood} | {serious} | {summary['exact']}/{summary['total']} ({100 * summary['exact'] / total:.0f} %) "
            f"| {summary['partial']} | {summary['fail']} | {100 * summary['fieldAccuracy']:.1f} % "
            f"| {seconds(run['loadMs'])} | {seconds(latency.get('p50'))} | {seconds(latency.get('p90'))} "
            f"| {seconds(ttft.get('p50'))} | {'–' if tps is None else f'{tps:.1f}'} |"
        )
    return lines


def by_feature(runs):
    """Exactos por funcionalidad y modelo."""
    features = []
    for run in runs:
        for item in run["summary"]["byFeature"]:
            if item["label"] not in features:
                features.append(item["label"])
    lines = ["| Funcionalidad | " + " | ".join(label(r) for r in runs) + " |", "|---" * (len(runs) + 1) + "|"]
    for feature in features:
        cells = []
        for run in runs:
            item = next((i for i in run["summary"]["byFeature"] if i["label"] == feature), None)
            cells.append("–" if item is None else f"{item['exact']}/{item['exact'] + item['partial'] + item['fail']}")
        lines.append(f"| {feature} | " + " | ".join(cells) + " |")
    return lines


def differences(runs):
    """Casos en los que no todos los modelos obtienen el mismo resultado."""
    outcomes = [{case["id"]: case for case in run["cases"]} for run in runs]
    ids = [case["id"] for case in runs[0]["cases"]]
    lines = ["| Caso | Frase | " + " | ".join(label(r) for r in runs) + " |", "|---" * (len(runs) + 2) + "|"]
    for case_id in ids:
        cells = [by_id.get(case_id) for by_id in outcomes]
        if len({c["outcome"] if c else None for c in cells}) == 1:
            continue
        prompt = next(c for c in cells if c)["prompt"].replace("|", "\\|")
        lines.append(
            f"| {case_id} | {prompt} | "
            + " | ".join("–" if c is None else f"{ICON[c['outcome']]} {seconds(c['totalMs'])}" for c in cells)
            + " |"
        )
    return lines if len(lines) > 2 else ["Todos los modelos obtienen el mismo resultado en cada caso."]


def main(argv):
    """Imprime la comparativa de las ejecuciones indicadas."""
    if not argv:
        print(__doc__)
        return 2
    runs = [load(path) for path in argv]
    print("# Comparativa del asistente\n")
    print("\n".join(overview(runs)))
    print("\n## Exactos por funcionalidad\n")
    print("\n".join(by_feature(runs)))
    if len(runs) > 1:
        print("\n## Casos con resultados distintos\n")
        print("\n".join(differences(runs)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
