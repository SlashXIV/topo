"""
Allege un modele ONNX FP32 en stockant ses poids en FP16, sans changer le calcul.

Chaque gros poids devient un poids FP16 suivi d'un Cast vers FP32. ONNX Runtime replie
ces Cast au chargement, AVANT de confier les noeuds a XNNPACK : l'inference reste en
FP32, a la meme vitesse. Le gain porte sur le fichier, pas sur la memoire vive.

A ne pas confondre avec une conversion du graphe entier en FP16, que le processeur
executerait en intercalant des conversions a chaque inference.

Usage :
    python ml/compact.py <modele_fp32.onnx> <sortie.onnx>
"""

import sys
from pathlib import Path

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

# Sous ce nombre d'elements, le noeud Cast pese autant que ce qu'il fait gagner.
MIN_ELEMENTS = 1024


def compact(source: Path, target: Path) -> None:
    model = onnx.load(str(source))
    graph = model.graph
    casts = []
    for weight in graph.initializer:
        if weight.data_type != TensorProto.FLOAT or np.prod(weight.dims) < MIN_ELEMENTS:
            continue
        values = numpy_helper.to_array(weight)
        if np.abs(values).max() > np.finfo(np.float16).max:
            raise SystemExit(f"{weight.name} depasse la plage du FP16")
        name = weight.name
        weight.CopyFrom(numpy_helper.from_array(values.astype(np.float16), f"{name}_fp16"))
        casts.append(helper.make_node("Cast", [f"{name}_fp16"], [name], f"{name}_cast", to=TensorProto.FLOAT))

    # En tete : ONNX exige qu'un noeud suive ceux dont il lit la sortie.
    nodes = casts + list(graph.node)
    del graph.node[:]
    graph.node.extend(nodes)
    onnx.checker.check_model(model, full_check=True)
    onnx.save(model, str(target))
    print(f"{target} : {source.stat().st_size / 1e6:.1f} -> {target.stat().st_size / 1e6:.1f} Mo, "
          f"{len(casts)} poids en FP16")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    compact(Path(sys.argv[1]), Path(sys.argv[2]))
