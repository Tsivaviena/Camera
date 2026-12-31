export interface TucanaDevice {
  id: string;
  roleId: number;
  logicalType: 0 | 1 | 2 | 6;
  facing: 'BACK' | 'FRONT';
  label: string;
  sensor: string;
  baseLens: 'UW' | 'MAIN' | 'TELE_2X' | 'TELE_5X' | 'MACRO' | 'FRONT';
  focalMm: number;
  aperture: number;
  physW: number;
  physH: number;
  pixelW: number;
  pixelH: number;
  maxZoom: number;
  hasOis: boolean;
  notes: string;
}

export interface OpticalMetrics {
  diagMm: number;
  dfovDeg: number;
  equiv35mm: number;
  megapixels: number;
}

export interface ZoomResolution {
  cameraId: string;
  label: string;
  sensor: string;
  requestedRatio: number;
  effectiveDeviceZoom: number;
  equiv35mm: number;
  effectiveDfovDeg: number;
  usingSat: boolean;
  switchingNote: string;
}

export type ModeCategory = 'hal-fallback' | 'public-ready';

export interface CameraModeSpec {
  id: string;
  name: string;
  category: ModeCategory;
  deviceId: string;
  sessionType: number;
  sessionName: string;
  halTags: string[];
  publicFallback: string;
  crashGuard: string;
  verificationStatus: 'À tester sur ROM' | 'Fiable en public';
  summary: string;
}

export const TUCANA_DEVICES: TucanaDevice[] = [
  { id: '0', roleId: 0, logicalType: 0, facing: 'BACK', label: 'Main (Wide)', sensor: 'Samsung S5KHMX 108 MP', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 10, hasOis: true, notes: 'OIS matériel confirmé ; 12 MP JPEG standard exposé (4032×3024), 108 MP via QCFA' },
  { id: '1', roleId: 1, logicalType: 0, facing: 'FRONT', label: 'Front', sensor: 'Samsung S5KGD1 32 MP', baseLens: 'FRONT', focalMm: 3.85, aperture: 2.0, physW: 5.248, physH: 3.9424, pixelW: 3280, pixelH: 2464, maxZoom: 10, hasOis: false, notes: '8 MP binned exposé ; miroir et écran blanc selfie' },
  { id: '2', roleId: 20, logicalType: 0, facing: 'BACK', label: 'Télé 2x', sensor: 'Samsung S5K2L7 12 MP', baseLens: 'TELE_2X', focalMm: 8.16, aperture: 2.0, physW: 5.6448, physH: 4.2336, pixelW: 4032, pixelH: 3024, maxZoom: 10, hasOis: false, notes: 'Focale portrait idéale (plage 2x à 3.7x)' },
  { id: '3', roleId: 21, logicalType: 0, facing: 'BACK', label: 'Ultra Grand-Angle', sensor: 'Sony IMX350 20 MP', baseLens: 'UW', focalMm: 2.35, aperture: 2.2, physW: 5.184, physH: 3.88, pixelW: 5184, pixelH: 3880, maxZoom: 10, hasOis: false, notes: 'Distorsion corrigeable en HAL (LDC)' },
  { id: '4', roleId: 22, logicalType: 0, facing: 'BACK', label: 'Macro', sensor: 'OmniVision OV02A10 2 MP', baseLens: 'MACRO', focalMm: 1.94, aperture: 2.4, physW: 1.792, physH: 1.344, pixelW: 1600, pixelH: 1200, maxZoom: 10, hasOis: false, notes: 'Focus fixe rapproché' },
  { id: '5', roleId: 23, logicalType: 0, facing: 'BACK', label: 'Télé 5x', sensor: 'OmniVision OV08A10 8 MP', baseLens: 'TELE_5X', focalMm: 8.74, aperture: 2.0, physW: 3.2901, physH: 2.4676, pixelW: 3264, pixelH: 2448, maxZoom: 10, hasOis: true, notes: 'OIS matériel vérifié (TeleOisSupported)' },
  { id: '6', roleId: 60, logicalType: 2, facing: 'BACK', label: 'PHOTO_SAT', sensor: 'Multi-capteurs (base Main)', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 50, hasOis: false, notes: 'Fusion continue multi-lentilles photo 1x–50x' },
  { id: '7', roleId: 61, logicalType: 1, facing: 'BACK', label: 'BOKEH', sensor: 'Logique Portrait (base Télé 2x)', baseLens: 'TELE_2X', focalMm: 8.16, aperture: 2.0, physW: 5.6448, physH: 4.2336, pixelW: 4032, pixelH: 3024, maxZoom: 10, hasOis: false, notes: 'Double bokeh matériel ArcSoft / MiBokeh' },
  { id: '8', roleId: 62, logicalType: 2, facing: 'BACK', label: 'VIDEO_SAT', sensor: 'Multi-capteurs vidéo (base Main)', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 50, hasOis: false, notes: 'Zoom continu vidéo multi-capteurs' },
  { id: '9', roleId: 63, logicalType: 1, facing: 'BACK', label: 'ULTRA_WIDE_BOKEH', sensor: 'Logique Bokeh UW (base Main)', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 10, hasOis: false, notes: 'Portrait large multi-capteurs' },
  { id: '10', roleId: 120, logicalType: 2, facing: 'BACK', label: 'TRIPLE_SAT', sensor: 'Logique 3 capteurs', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 50, hasOis: false, notes: 'Pipeline SAT triple capteur' },
  { id: '11', roleId: 180, logicalType: 2, facing: 'BACK', label: 'STANDALONE_SAT', sensor: 'Logique SAT autonome', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 50, hasOis: false, notes: 'Variante SAT autonome' },
  { id: '12', roleId: 100, logicalType: 6, facing: 'BACK', label: 'VIRTUAL_BACK', sensor: 'Virtuel arrière', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 50, hasOis: false, notes: 'Périphérique virtuel backend' },
  { id: '13', roleId: 101, logicalType: 6, facing: 'FRONT', label: 'VIRTUAL_FRONT', sensor: 'Virtuel avant', baseLens: 'FRONT', focalMm: 3.85, aperture: 2.0, physW: 5.248, physH: 3.9424, pixelW: 3280, pixelH: 2464, maxZoom: 50, hasOis: false, notes: 'Périphérique virtuel selfie' },
  { id: '14', roleId: 102, logicalType: 6, facing: 'BACK', label: 'PARALLEL_VIRTUAL', sensor: 'Virtuel parallèle', baseLens: 'MAIN', focalMm: 6.74, aperture: 1.69, physW: 9.6256, physH: 7.2192, pixelW: 6016, pixelH: 4512, maxZoom: 50, hasOis: false, notes: 'Pipeline parallèle / Algoup' },
];

export const CAMERA_MODES: CameraModeSpec[] = [
  {
    id: '108mp',
    name: '108 MP (UltraPixel)',
    category: 'hal-fallback',
    deviceId: '0 (Main)',
    sessionType: 32775,
    sessionName: 'QCFA',
    halTags: ['org.codeaurora.qcamera3.quadra_cfa.is_qcfa_sensor', 'xiaomi.remosaic.enabled', 'xiaomi.superResolution.enabled'],
    publicFallback: 'Capture standard maximale exposée par la HAL (4032×3024 JPEG sur ID 0 si QCFA refusé).',
    crashGuard: 'SafeSessionFactory teste 32775 une seule fois ; en cas de refus, bascule en SESSION_TYPE_NORMAL (0) et mémorise le refus.',
    verificationStatus: 'À tester sur ROM',
    summary: 'Tente le remosaic matériel S5KHMX en session QCFA si le module Magisk et la HAL l’acceptent.',
  },
  {
    id: 'portrait',
    name: 'Portrait (Bokeh)',
    category: 'hal-fallback',
    deviceId: '7 (BOKEH) / 2 (Télé 2x)',
    sessionType: 36864,
    sessionName: 'ALGO_UP_DUAL_BOKEH',
    halTags: ['xiaomi.bokeh.enabled', 'xiaomi.bokehrear.enabled', 'xiaomi.bokeh.fNumberApplied', 'xiaomi.bokeh.hdrEnabled'],
    publicFallback: 'Ouverture sur le Télé 2x (ID 2) avec bokeh radial progressif logiciel réglable f/1.4 → f/16.',
    crashGuard: 'Évite les crashs mémoire via downscale temporaire du flou et recyclage explicite des Bitmaps.',
    verificationStatus: 'À tester sur ROM',
    summary: 'Bokeh matériel multi-capteurs si autorisé, sinon flou progressif contrôlable sur l’optique portrait 2x.',
  },
  {
    id: 'pro',
    name: 'Pro (Manuel + RAW)',
    category: 'public-ready',
    deviceId: 'Tous capteurs physiques',
    sessionType: 32771,
    sessionName: 'MANUAL',
    halTags: ['xiaomi.camera.awb.cct', 'org.codeaurora.qcamera3.sharpness.strength', 'org.codeaurora.qcamera3.contrast.level'],
    publicFallback: '100 % natif Camera2 : ISO, vitesse d’obturation, focus manuel dioptries, WB Kelvin→RGB, EV, histogramme live et RAW/DNG.',
    crashGuard: 'Toutes les valeurs ISO, exposition et focus sont bornées aux plages réelles SENSOR_INFO_* du capteur actif.',
    verificationStatus: 'Fiable en public',
    summary: 'Contrôle manuel complet avec histogramme de luminance en temps réel et sauvegarde Adobe DNG si supportée.',
  },
  {
    id: 'video',
    name: 'Vidéo (4K / EIS)',
    category: 'public-ready',
    deviceId: '8 (VIDEO_SAT) / 0 (Main)',
    sessionType: 32781,
    sessionName: 'VIDEO_SUPEREIS',
    halTags: ['com.vidhance.autozoom.mode', 'org.codeaurora.qcamera3.sessionParameters.EnableMFHDR', 'xiaomi.video.recordControl'],
    publicFallback: 'MediaRecorder 4K/1080p 30 fps H.264/AAC avec CONTROL_VIDEO_STABILIZATION_MODE standard.',
    crashGuard: 'Arrêt et libération ordonnés de MediaRecorder + écriture propre dans MediaStore (Movies/TucanaCam).',
    verificationStatus: 'Fiable en public',
    summary: 'Enregistrement fiable dès le mode Public, avec tentative SuperEIS et VIDEO_SAT en mode privilégié.',
  },
  {
    id: 'night',
    name: 'Mode nuit',
    category: 'hal-fallback',
    deviceId: '0 (Main)',
    sessionType: 32778,
    sessionName: 'SUPER_NIGHT',
    halTags: ['xiaomi.supernight.enabled', 'xiaomi.mfnr.enabled', 'xiaomi.hht.enabled', 'xiaomi.supernight.checker'],
    publicFallback: 'Rafale multi-exposition (3 images EV 0/+2/+4) fusionnées avec relèvement des basses lumières.',
    crashGuard: 'Résolution plafonnée à 2560 px pendant la fusion logicielle pour éviter tout OutOfMemoryError.',
    verificationStatus: 'À tester sur ROM',
    summary: 'Prise de vue nocturne HAL SuperNight avec repli automatique en empilement logiciel multi-images.',
  },
  {
    id: 'filters',
    name: 'Filtres (8 looks)',
    category: 'public-ready',
    deviceId: 'Capteur actif',
    sessionType: 32769,
    sessionName: 'MIUI_BACK',
    halTags: ['xiaomi.videofilter.filterApplied', 'xiaomi.colorenhancement.enabled'],
    publicFallback: 'Moteur ColorMatrix embarqué (Naturel, Éclatant, Cinéma, Heure dorée, Nordique, N&B Leica, Argentique, Nocturne).',
    crashGuard: 'Zéro dépendance externe ni shader GL fragile ; fonctionne à 100 % hors ligne sur toutes les ROM.',
    verificationStatus: 'Fiable en public',
    summary: 'Étalonnage colorimétrique immédiat et personnalisable appliqué après capture avec préservation EXIF.',
  },
  {
    id: 'ai',
    name: 'AI Cam',
    category: 'hal-fallback',
    deviceId: '6 (PHOTO_SAT) / 0 (Main)',
    sessionType: 36866,
    sessionName: 'ALGO_UP_SAT',
    halTags: ['xiaomi.ai.asd.enabled', 'xiaomi.ai.asd.sceneDetected', 'xiaomi.ai.add.lensDirtyDetected', 'xiaomi.ai.asd.AiMoonEffectEnabled'],
    publicFallback: 'Classifieur visuel local hors ligne (Nuit, Paysage, Ciel, Végétation, Intérieur chaud) sans appel cloud.',
    crashGuard: 'Échantillonnage réduit à 96×72 px espacé de 450 ms pour ne jamais ralentir le viseur.',
    verificationStatus: 'À tester sur ROM',
    summary: 'Détecte les scènes via la HAL Xiaomi si accessible, sinon ajuste contraste et saturation localement.',
  },
  {
    id: 'hdr-flash',
    name: 'HDR & Flash',
    category: 'public-ready',
    deviceId: 'Capteur actif',
    sessionType: 0,
    sessionName: 'NORMAL',
    halTags: ['xiaomi.hdr.enabled', 'xiaomi.hdr.hdrChecker.enabled', 'xiaomi.snapshot.front.ScreenLighting.enabled'],
    publicFallback: 'HDR : bracketing 3 vues (-4/0/+4 EV) avec fusion pondérée. Flash : Auto/On/Torche + écran blanc haute luminosité en selfie.',
    crashGuard: 'Vérifie FLASH_INFO_AVAILABLE avant d’appliquer AE_MODE flash afin d’éviter tout refus sur lentilles sans flash.',
    verificationStatus: 'Fiable en public',
    summary: 'HDR et gestion flash complets à l’arrière comme à l’avant.',
  },
  {
    id: 'zoom',
    name: 'Zoom continu (0.6x–50x)',
    category: 'hal-fallback',
    deviceId: '6 (SAT) ou 3 / 0 / 2 / 5',
    sessionType: 36866,
    sessionName: 'ALGO_UP_SAT',
    halTags: ['xiaomi.sat.targetzoom', 'xiaomi.satIsZooming.satIsZooming', 'xiaomi.smoothTransition.enabled', 'xiaomi.smoothTransition.fallback', 'xiaomi.capturefusion.isFusionOn'],
    publicFallback: 'Bascule automatique aux seuils optiques Tucana : UW (≤0.99x), Main (1–1.99x), Télé 2x (2–3.69x), Télé 5x (≥3.7x jusqu’à 10x).',
    crashGuard: 'Debounce 90 ms + verrou atomique openingLock lors des changements de capteur pour empêcher tout crash CameraDevice.',
    verificationStatus: 'À tester sur ROM',
    summary: 'Pincement tactile et curseur continu avec bascule propre entre les 4 objectifs arrière ou via SAT.',
  },
];

export const ZOOM_THRESHOLDS = {
  uwMax: 0.99,
  tele2xMin: 2.0,
  tele5xMin: 3.7,
  publicMax: 10.0,
  satMax: 50.0,
} as const;

export function computeOpticalMetrics(device: TucanaDevice): OpticalMetrics {
  const diagMm = Math.hypot(device.physW, device.physH);
  const dfovDeg = (2 * Math.atan(diagMm / (2 * device.focalMm)) * 180) / Math.PI;
  const equiv35mm = (device.focalMm * 43.2666153) / diagMm;
  const megapixels = (device.pixelW * device.pixelH) / 1_000_000;
  return {
    diagMm: Number(diagMm.toFixed(2)),
    dfovDeg: Number(dfovDeg.toFixed(1)),
    equiv35mm: Number(equiv35mm.toFixed(1)),
    megapixels: Number(megapixels.toFixed(1)),
  };
}

export function resolveTucanaZoom(requestedRatio: number, useSat: boolean, isVideo = false): ZoomResolution {
  const clamped = Math.max(0.6, Math.min(useSat ? ZOOM_THRESHOLDS.satMax : ZOOM_THRESHOLDS.publicMax, requestedRatio));
  const roundedRatio = Number(clamped.toFixed(2));

  if (useSat) {
    const satDevice = TUCANA_DEVICES.find((d) => d.id === (isVideo ? '8' : '6'))!;
    const baseMain = computeOpticalMetrics(TUCANA_DEVICES[0]);
    const equiv35 = Number((baseMain.equiv35mm * clamped).toFixed(1));
    const effectiveDfov = Number(
      ((2 * Math.atan(Math.hypot(TUCANA_DEVICES[0].physW, TUCANA_DEVICES[0].physH) / (2 * TUCANA_DEVICES[0].focalMm * clamped)) * 180) / Math.PI).toFixed(1)
    );
    return {
      cameraId: satDevice.id,
      label: `${satDevice.label} (fusion continue)`,
      sensor: satDevice.sensor,
      requestedRatio: roundedRatio,
      effectiveDeviceZoom: roundedRatio,
      equiv35mm: equiv35,
      effectiveDfovDeg: effectiveDfov,
      usingSat: true,
      switchingNote: `Piloté par xiaomi.sat.targetzoom=${roundedRatio.toFixed(2)} sans fermeture de session.`,
    };
  }

  let selected = TUCANA_DEVICES[0];
  let deviceZoom = clamped;
  let note = 'Capteur principal S5KHMX actif avec recadrage numérique progressif.';

  if (clamped <= ZOOM_THRESHOLDS.uwMax) {
    selected = TUCANA_DEVICES[3];
    deviceZoom = Math.max(1, clamped / 0.6);
    note = 'Bascule sur Sony IMX350 (ID 3) pour couvrir 0.6x–0.99x.';
  } else if (clamped >= ZOOM_THRESHOLDS.tele5xMin) {
    selected = TUCANA_DEVICES[5];
    deviceZoom = Math.max(1, Math.min(selected.maxZoom, clamped / 5.0));
    note = 'Bascule sur OmniVision OV08A10 (ID 5, OIS actif) dès 3.7x.';
  } else if (clamped >= ZOOM_THRESHOLDS.tele2xMin) {
    selected = TUCANA_DEVICES[2];
    deviceZoom = Math.max(1, Math.min(selected.maxZoom, clamped / 2.0));
    note = 'Bascule sur Samsung S5K2L7 (ID 2) pour la plage 2.0x–3.69x.';
  }

  const base = computeOpticalMetrics(selected);
  const effectiveDfov = Number(
    ((2 * Math.atan(base.diagMm / (2 * selected.focalMm * deviceZoom)) * 180) / Math.PI).toFixed(1)
  );
  return {
    cameraId: selected.id,
    label: selected.label,
    sensor: selected.sensor,
    requestedRatio: roundedRatio,
    effectiveDeviceZoom: Number(deviceZoom.toFixed(2)),
    equiv35mm: Number((base.equiv35mm * deviceZoom).toFixed(1)),
    effectiveDfovDeg: effectiveDfov,
    usingSat: false,
    switchingNote: note,
  };
}

export function isValidAndroidPackageName(pkg: string): boolean {
  return /^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/.test(pkg.trim());
}

export function generatePrivAppXml(pkg: string): string {
  const safePkg = pkg.trim() || 'com.tucana.camera';
  const perms = [
    'android.permission.ACCESS_NETWORK_STATE',
    'android.permission.CHANGE_NETWORK_STATE',
    'android.permission.CHANGE_WIFI_STATE',
    'android.permission.CONTROL_DISPLAY_BRIGHTNESS',
    'android.permission.DEVICE_POWER',
    'android.permission.FOREGROUND_SERVICE',
    'android.permission.INJECT_EVENTS',
    'android.permission.INTERACT_ACROSS_USERS',
    'android.permission.INTERACT_ACROSS_USERS_FULL',
    'android.permission.LOG_COMPAT_CHANGE',
    'android.permission.MODIFY_AUDIO_SETTINGS',
    'android.permission.PACKAGE_USAGE_STATS',
    'android.permission.READ_COMPAT_CHANGE_CONFIG',
    'android.permission.START_ACTIVITIES_FROM_BACKGROUND',
    'android.permission.SYSTEM_CAMERA',
    'android.permission.WRITE_MEDIA_STORAGE',
    'android.permission.WRITE_SECURE_SETTINGS',
    'android.permission.WRITE_SETTINGS',
  ];
  return [
    '<?xml version="1.0" encoding="utf-8"?>',
    '<permissions>',
    `    <privapp-permissions package="${safePkg}">`,
    ...perms.map((p) => `        <permission name="${p}"/>`),
    '    </privapp-permissions>',
    '</permissions>',
  ].join('\n');
}

export function generateHiddenApiXml(pkg: string): string {
  const safePkg = pkg.trim() || 'com.tucana.camera';
  return [
    '<?xml version="1.0" encoding="utf-8"?>',
    '<config>',
    `    <hidden-api-whitelisted-app package="${safePkg}"/>`,
    '</config>',
  ].join('\n');
}

export function generateModuleProp(pkg: string, versionName: string): string {
  const safeVer = versionName.trim() || '1.0.0';
  return [
    'id=tucanacam',
    'name=TucanaCam (priv-app + hiddenapi)',
    `version=${safeVer}`,
    'versionCode=1',
    'author=TucanaCam',
    `description=Module priv-app + hiddenapi pour ${pkg.trim() || 'com.tucana.camera'} sur Xiaomi Tucana.`,
  ].join('\n');
}
