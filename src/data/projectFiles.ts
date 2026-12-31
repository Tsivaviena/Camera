import buildApkYml from '../../.github/workflows/build-apk.yml?raw';
import readmeAndroid from '../../README-ANDROID.md?raw';
import settingsGradle from '../../android-app/settings.gradle.kts?raw';
import rootGradle from '../../android-app/build.gradle.kts?raw';
import appGradle from '../../android-app/app/build.gradle.kts?raw';
import manifestXml from '../../android-app/app/src/main/AndroidManifest.xml?raw';
import tucanaModelsKt from '../../android-app/app/src/main/java/com/tucana/camera/core/TucanaModels.kt?raw';
import vendorTagBridgeKt from '../../android-app/app/src/main/java/com/tucana/camera/core/VendorTagBridge.kt?raw';
import tucanaInventoryKt from '../../android-app/app/src/main/java/com/tucana/camera/core/TucanaInventory.kt?raw';
import safeSessionFactoryKt from '../../android-app/app/src/main/java/com/tucana/camera/core/SafeSessionFactory.kt?raw';
import halCapabilityProbeKt from '../../android-app/app/src/main/java/com/tucana/camera/core/HalCapabilityProbe.kt?raw';
import tucanaLoggerKt from '../../android-app/app/src/main/java/com/tucana/camera/core/TucanaLogger.kt?raw';
import imageProcessingKt from '../../android-app/app/src/main/java/com/tucana/camera/core/ImageProcessingEngine.kt?raw';
import cameraControllerKt from '../../android-app/app/src/main/java/com/tucana/camera/core/TucanaCameraController.kt?raw';
import cameraScreenKt from '../../android-app/app/src/main/java/com/tucana/camera/ui/CameraScreen.kt?raw';
import mainActivityKt from '../../android-app/app/src/main/java/com/tucana/camera/ui/MainActivity.kt?raw';
import moduleProp from '../../magisk-module/module.prop?raw';
import privAppXml from '../../magisk-module/system/etc/permissions/privapp-permissions-tucanacam.xml?raw';
import hiddenApiXml from '../../magisk-module/system/etc/sysconfig/tucanacam-hiddenapi.xml?raw';
import customizeSh from '../../magisk-module/customize.sh?raw';
import postFsDataSh from '../../magisk-module/post-fs-data.sh?raw';

export interface ProjectFileEntry {
  path: string;
  group: 'CI & Guide' | 'Kotlin Camera2' | 'Interface Compose' | 'Gradle & Manifest' | 'Module Magisk';
  summary: string;
  content: string;
}

export const PROJECT_FILES: ProjectFileEntry[] = [
  { path: '.github/workflows/build-apk.yml', group: 'CI & Guide', summary: 'Compile APK debug/release et empaquette le zip Magisk sur GitHub Actions', content: buildApkYml },
  { path: 'README-ANDROID.md', group: 'CI & Guide', summary: 'Instructions de push, compilation et diagnostic sur Tucana', content: readmeAndroid },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/TucanaCameraController.kt', group: 'Kotlin Camera2', summary: 'Orchestrateur Camera2 : 8 modes, zoom continu, vidéo 4K, HDR/Nuit, RAW', content: cameraControllerKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/VendorTagBridge.kt', group: 'Kotlin Camera2', summary: 'Accès sécurisé par réflexion aux clés vendor Xiaomi / Qualcomm', content: vendorTagBridgeKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/TucanaInventory.kt', group: 'Kotlin Camera2', summary: 'Détection des 15 IDs HAL, heuristique optique et sélecteur de zoom', content: tucanaInventoryKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/SafeSessionFactory.kt', group: 'Kotlin Camera2', summary: 'Tentative sessionType MIUI avec cache des refus et repli normal immédiat', content: safeSessionFactoryKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/ImageProcessingEngine.kt', group: 'Kotlin Camera2', summary: 'Fusion HDR/Nuit, bokeh logiciel, 8 filtres, AI locale, histogramme, watermark', content: imageProcessingKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/HalCapabilityProbe.kt', group: 'Kotlin Camera2', summary: 'Export JSON du diagnostic des caméras et sessions vers Téléchargements', content: halCapabilityProbeKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/TucanaLogger.kt', group: 'Kotlin Camera2', summary: 'Journal persistant (250 événements), handler de crash fatal et snapshot matériel/RAM', content: tucanaLoggerKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/core/TucanaModels.kt', group: 'Kotlin Camera2', summary: 'Modèles, rôles Tucana, sessionTypes et presets de filtres', content: tucanaModelsKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/ui/CameraScreen.kt', group: 'Interface Compose', summary: 'Viseur tactile pinch-to-zoom, barres Pro/Filtres/Portrait et diagnostic', content: cameraScreenKt },
  { path: 'android-app/app/src/main/java/com/tucana/camera/ui/MainActivity.kt', group: 'Interface Compose', summary: 'Permissions runtime, déclencheur volume et cycle de vie sécurisé', content: mainActivityKt },
  { path: 'android-app/app/build.gradle.kts', group: 'Gradle & Manifest', summary: 'Configuration AGP 8.7.3, Kotlin 2.0.21, Compose et SDK 35', content: appGradle },
  { path: 'android-app/build.gradle.kts', group: 'Gradle & Manifest', summary: 'Déclaration des plugins Gradle', content: rootGradle },
  { path: 'android-app/settings.gradle.kts', group: 'Gradle & Manifest', summary: 'Dépôts Gradle et inclusion :app', content: settingsGradle },
  { path: 'android-app/app/src/main/AndroidManifest.xml', group: 'Gradle & Manifest', summary: 'Permissions runtime SDK 35 + permissions privilégiées optionnelles', content: manifestXml },
  { path: 'magisk-module/module.prop', group: 'Module Magisk', summary: 'Métadonnées du module Magisk / KernelSU', content: moduleProp },
  { path: 'magisk-module/system/etc/permissions/privapp-permissions-tucanacam.xml', group: 'Module Magisk', summary: 'Les 18 permissions priv-app extraites de votre analyse', content: privAppXml },
  { path: 'magisk-module/system/etc/sysconfig/tucanacam-hiddenapi.xml', group: 'Module Magisk', summary: 'Liste blanche hiddenapi pour la réflexion des vendor tags', content: hiddenApiXml },
  { path: 'magisk-module/customize.sh', group: 'Module Magisk', summary: 'Script de permissions système lors du flash Magisk', content: customizeSh },
  { path: 'magisk-module/post-fs-data.sh', group: 'Module Magisk', summary: 'Ajoute com.tucana.camera aux listes aux/privapp pour débloquer les IDs 2..14', content: postFsDataSh },
];
