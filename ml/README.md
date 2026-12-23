# Workstream ML (hors build Gradle)

Ce dossier contient la chaine Python produisant les modeles embarques par `:vision`.
Il est volontairement **hors du build Gradle** : le cycle de vie d'un modele
(dataset, entrainement, evaluation) n'a rien a voir avec celui d'une application.

## Etat actuel

Deux modeles embarques : `holds.onnx`, YOLO11n affine ici (prises et volumes, 5,4 Mo), et
`depth.onnx`, Depth Anything V2 Small tel que publie (relief, 27 Mo). L'application reste
complete sans eux : l'ajout manuel des prises est le chemin nominal, la detection le pre-remplit
derriere l'interface `HoldDetector` de `:core:domain`.

## Modele de substitution

Pour les tests, `export_placeholder.py` exporte un YOLO nano generique (COCO) au meme format de
sortie que le modele de prises, et calcule la reference des tests instrumentes de `:vision` par un
miroir NumPy du code natif. Sous licence AGPL-3.0 : il reste dans les ressources de test, hors
git, et n'entre jamais dans l'APK livre.

```bash
python -m venv ml/.venv
ml/.venv/Scripts/python -m pip install ultralytics onnxruntime pillow numpy
ml/.venv/Scripts/python ml/export_placeholder.py
```

## Modele de prises

```bash
export ROBOFLOW_API_KEY=...          # compte gratuit Roboflow ; jamais dans un fichier
ml/.venv/Scripts/python ml/fetch_datasets.py   # telecharge et fusionne en une classe
ml/.venv/Scripts/python ml/train.py            # GPU, evaluation sur test, export FP32, FP16 stocke et INT8
```

Le modele produit n'est pas versionne (`*.onnx`) : `holds_fp16.onnx` se copie a la main dans
`vision/src/main/assets/models/holds.onnx` apres lecture des metriques. C'est le modele FP32 dont
les poids sont stockes en FP16 (`compact.py`), deux fois plus leger : ONNX Runtime les ramene en
FP32 au chargement, le calcul ne change pas. Un build de publication
**refuse de se construire** sans lui, pour ne jamais livrer une application privee de detection
sans le savoir ; `-Ptopo.allowMissingModel=true` leve le verrou en connaissance de cause.

Le modele embarque distingue les prises des volumes, pour que le filtre par couleur garde les
volumes sans garder les petites prises grises :

```bash
ml/.venv/Scripts/python ml/fetch_datasets.py --volumes   # seul Blackcreed distingue les volumes
ml/.venv/Scripts/python ml/train.py --volumes            # sortie : ml/runs/holds_volumes/export/
```

L'entrainement utilise le GPU s'il est disponible : installer PyTorch depuis l'index CUDA
(`--index-url https://download.pytorch.org/whl/cu128`), la roue par defaut etant CPU.

### Jeux de donnees et attribution

Tous sous licence [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), fusionnes en une
seule classe « prise » (prises et volumes confondus), decoupages d'origine conserves :

| Jeu | Auteur | Version | Images sources |
|---|---|---|---|
| [Climbing Holds and Volumes](https://universe.roboflow.com/blackcreed-xpgxh/climbing-holds-and-volumes) | Blackcreed | 14 | 1 717 |
| [Climbing Holds Detector](https://universe.roboflow.com/gabriel-murry-hbznu/climbing-holds-detector) | Gabriel Murry | 4 | 86 |
| [Hold Detector](https://universe.roboflow.com/climb-ai/hold-detector-rnvkl) | Climb AI | 2 | 47 |

Ecarte : [Climbing Holds (Brage)](https://universe.roboflow.com/brage-drnsc/climbing-holds-mavv2),
annote de facon clairsemee — une prise non etiquetee est apprise comme du fond.

## Modele de relief (vue 3D de l'application)

`depth_model.py` telecharge **Depth Anything V2 Small** en ONNX INT8 (onnx-community, 27 Mo,
Apache-2.0), en verifie l'empreinte SHA-256, le depose dans
`vision/src/main/assets/models/depth.onnx` et calcule la reference des tests instrumentes par un
miroir NumPy de `depth_estimator.cpp`. Comme pour le modele de prises, un build de publication
refuse de se construire sans lui.

```bash
ml/.venv/Scripts/python ml/depth_model.py
```

Variante choisie sur mesure (Xiaomi, 392x518, `DepthModelBenchmark`) : INT8 ~400 ms, FP16
796 ms, q4f16 791 ms ; XNNPACK refuse les trois (Resize de la tete), la session reste sur le
CPU d'ONNX Runtime. Fidelite de l'INT8 contre FP32 sur six photos de Villenave : correlation
>= 0,997.

## Scene 3D pour le portfolio

`scene3d/export_scene.py` exporte un bloc en « paquet de scene » (~265 Ko) pour la visionneuse
web du portfolio : photo recadree sur le bloc, relief estime par **Depth Anything V2 Small**,
contour de chaque prise par **SAM 2.1 tiny** — tous deux Apache-2.0 ; les variantes Base et
Large de Depth Anything V2 sont non commerciales et ne doivent pas etre substituees. Les prises
sont celles que l'utilisateur a gardees et corrigees dans l'application.

```bash
ml/.venv/Scripts/python -m pip install "transformers>=4.56" accelerate opencv-python
ml/.venv/Scripts/python ml/scene3d/export_scene.py <topo.db> <dossier_photos> <id_bloc> <sortie>
```

Relire l'image `_controle.jpg` produite (contours + profondeur) avant toute publication.

## Chaine cible

1. Dataset de prises d'escalade annotees (boites englobantes).
2. Fine-tuning d'un YOLO nano.
3. Export ONNX (opset fige).
4. Poids stockes en FP16, cible ~5 Mo. L'INT8, mesure plus lent et moins precis, est ecarte.
5. Validation mAP50 avant integration.

## Critere d'integration

Le modele n'entre dans `vision/src/main/assets/models/holds.onnx` que s'il tient ces trois
conditions : mAP50 mesuree sur un jeu de validation tenu a l'ecart, latence
d'inference sous 100 ms sur appareil physique ARM64, et taille compatible avec
la cible d'APK.
