#!/usr/bin/env python3
"""Recolore os gradientes da animação de abertura (Lottie) p/ verde/amarelo/azul.

Roda no build (apply-branding.sh). Só troca as cores dos stops de gradiente
(gf/gs); preenchimentos sólidos (play branco) e a animação ficam intactos.
Idempotente: rodar de novo produz o mesmo resultado.
"""
import json
import pathlib
import sys

# Degradê BR: verde -> amarelo -> azul.
STOPS = [(0.0, (0.0, 0.78, 0.33)), (0.5, (1.0, 0.84, 0.0)), (1.0, (0.16, 0.38, 1.0))]


def br_color(t):
    t = max(0.0, min(1.0, t))
    for (t0, c0), (t1, c1) in zip(STOPS, STOPS[1:]):
        if t <= t1:
            f = 0.0 if t1 == t0 else (t - t0) / (t1 - t0)
            return tuple(round(a + (b - a) * f, 4) for a, b in zip(c0, c1))
    return STOPS[-1][1]


def recolor(node):
    if isinstance(node, dict):
        if node.get("ty") in ("gf", "gs"):
            gradient = node.get("g") or {}
            stops = (gradient.get("k") or {}).get("k")
            count = gradient.get("p")
            if isinstance(stops, list) and isinstance(count, int) and len(stops) >= count * 4:
                for i in range(count):
                    base = i * 4
                    r, g, b = br_color(stops[base])
                    stops[base + 1], stops[base + 2], stops[base + 3] = r, g, b
        for value in node.values():
            recolor(value)
    elif isinstance(node, list):
        for value in node:
            recolor(value)


def main(paths):
    for path in paths:
        file = pathlib.Path(path)
        if not file.exists():
            continue
        data = json.loads(file.read_text())
        recolor(data)
        file.write_text(json.dumps(data, separators=(",", ":")))
        print(f"recolorido: {path}")


if __name__ == "__main__":
    main(sys.argv[1:])
