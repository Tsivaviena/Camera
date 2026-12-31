# TucanaCam — Application caméra Android pour Xiaomi Tucana (Mi CC9 Pro / Mi Note 10)

Ce dépôt contient un projet Android Kotlin/Camera2 complet sous `android-app/`, le module Magisk sous `magisk-module/` et le workflow GitHub Actions sous `.github/workflows/build-apk.yml`.

## Compilation automatique sur GitHub Actions
1. Poussez ce dépôt sur GitHub (branche `main` ou `master`).
2. Allez dans l'onglet **Actions** → **Build TucanaCam APK & Magisk Module**.
3. Téléchargez les artefacts produits :
   - `TucanaCam-debug-apk` (`app-debug.apk`, installable directement en mode Public sans root)
   - `TucanaCam-release-unsigned-apk` (`app-release-unsigned.apk`, à signer si besoin)
   - `TucanaCam-magisk-module` (`tucanacam-magisk.zip`, à flasher via Magisk / KernelSU / APatch pour activer `priv-app` + `hiddenapi`)

## Modes inclus (HAL-first + repli sécurisé)
- **108 MP** : tente `sessionType=32775` (QCFA) + `xiaomi.remosaic.enabled` ; repli 27 MP (`6016×4512`) si refusé.
- **Portrait (Bokeh)** : tente device `7` (role `61`) + `36864` + `xiaomi.bokeh.fNumberApplied` ; repli bokeh logiciel réglable `f/1.4..f/16`.
- **Pro** : ISO, vitesse, focus manuel (dioptries), WB Kelvin, EV, histogramme live, RAW/DNG si exposé.
- **Vidéo** : 4K / 1080p, EIS, tente `VIDEO_SUPEREIS (32781)` et `VIDEO_SAT (8)` avec repli standard.
- **Mode nuit** : tente `32778 (SUPER_NIGHT)` + `xiaomi.supernight.enabled` ; repli rafale multi-exposition fusionnée.
- **Filtres** : 8 looks intégrés (Naturel, Éclatant, Cinéma, Heure dorée, Nordique, N&B Leica, Argentique, Nocturne) + tags optionnels.
- **AI Cam** : lit `xiaomi.ai.asd.sceneDetected` et `lensDirtyDetected` en HAL, repli classifieur local hors ligne.
- **HDR & Flash** : Auto/On/Off, bracketing EV `-4/0/+4` en repli, torche et écran blanc selfie.
- **Zoom continu (`0.6x` → `50x`)** : tente `PHOTO_SAT (6)` / `VIDEO_SAT (8)` ; repli bascule fluide UW `3`, Main `0`, Tele 2x `2`, Tele 5x `5`.

## Diagnostic sur l'appareil
Ouvrez l'icône **Info** en haut à droite de l'app → **Exporter JSON**. Le rapport `tucanacam_probe_*.json` est enregistré dans `Téléchargements` avec les 15 IDs détectés, les `sessionType` acceptés/refusés et le statut de la réflexion `VendorTag`.
