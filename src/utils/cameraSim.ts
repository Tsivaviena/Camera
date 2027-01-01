export type SimModeId =
  | 'ULTRA_108MP'
  | 'PORTRAIT'
  | 'PHOTO'
  | 'PRO'
  | 'VIDEO'
  | 'NIGHT'
  | 'FILTERS'
  | 'AI_CAM';

export type SimLensKind =
  | 'ULTRA_WIDE'
  | 'MAIN'
  | 'TELE_2X'
  | 'TELE_5X'
  | 'MACRO'
  | 'FRONT';

export type SimHdrMode = 'OFF' | 'AUTO' | 'ON';
export type SimFlashMode = 'OFF' | 'AUTO' | 'ON' | 'TORCH';
export type SimSceneKey = 'street' | 'portrait' | 'macro' | 'selfie' | 'night';

export interface SimModeSpec {
  id: SimModeId;
  label: string;
  preferredSessionType: number;
  sessionName: string;
  aspect: '4:3' | '16:9';
  defaultScene: SimSceneKey;
  uiRules: string[];
  miuiNote: string;
}

export interface SimFilterPreset {
  id: string;
  label: string;
  contrast: number;
  saturation: number;
  warmth: number;
  tintGreen: number;
  fade: number;
  mono: boolean;
}

export interface SimProParams {
  autoIso: boolean;
  iso: number;
  autoShutter: boolean;
  shutterNs: number;
  autoFocus: boolean;
  focusDistance: number;
  autoWb: boolean;
  wbKelvin: number;
  captureRaw: boolean;
}

export interface SimCameraState {
  mode: SimModeId;
  isFrontCamera: boolean;
  zoomRatio: number;
  activeLens: SimLensKind;
  hdrMode: SimHdrMode;
  flashMode: SimFlashMode;
  portraitFNumber: number;
  activeFilterId: string;
  watermarkEnabled: boolean;
  gridEnabled: boolean;
  mirrorFront: boolean;
  video4k: boolean;
  eisEnabled: boolean;
  isRecording: boolean;
  recordingSeconds: number;
  proParams: SimProParams;
  selectedSceneOverride: SimSceneKey | null;
}

export interface SimLensResolution {
  cameraId: string;
  lensKind: SimLensKind;
  lensLabel: string;
  sensorName: string;
  sessionType: number;
  pipelineLabel: string;
  equiv35mm: number;
  focalMm: number;
  aperture: number;
  cropFactor: number;
  resolutionLabel: string;
  isoRange: [number, number];
  supportsRaw: boolean;
  supportsAf: boolean;
  minFocusDistance: number;
  hasOis: boolean;
}

// True optical ratios measured from Tucana Camera2 probe (equiv35mm / 24.24mm)
export const SIM_OPTICAL_UW = 0.65;
export const SIM_OPTICAL_TELE_2X = 2.06;
export const SIM_OPTICAL_TELE_5X = 3.79;

export const SIM_MODES: SimModeSpec[] = [
  {
    id: 'ULTRA_108MP',
    label: '108 MP',
    preferredSessionType: 32775,
    sessionName: 'QCFA',
    aspect: '4:3',
    defaultScene: 'street',
    uiRules: [
      'Verrouillé sur le capteur principal ID 0 (seul capteur arrière QCFA 12032×9024).',
      'Barre de zoom, Macro et pincement désactivés pour éviter d’envoyer la session 32775 aux capteurs incompatibles.',
      'Capture directe JPEG avec orientation EXIF corrigée (sans décodage Bitmap RAM).',
    ],
    miuiNote: 'MIUI Camera verrouille aussi le mode 108 MP sur 1x (ID 0).',
  },
  {
    id: 'PORTRAIT',
    label: 'Portrait',
    preferredSessionType: 32769,
    sessionName: 'MIUI_BACK',
    aspect: '4:3',
    defaultScene: 'portrait',
    uiRules: [
      'Sélecteur restreint à 1x (ID 0, groupe) et 2x (ID 2, 50 mm flatteur).',
      '0.6x, 5x, 10x, Macro et le rail continu sont masqués.',
      'Tiroir inférieur : réglage d’ouverture simulée Bokeh f/1.4 à f/16.',
    ],
    miuiNote: 'Exactement comme MIUI Camera, les grands zooms sont écartés en Portrait.',
  },
  {
    id: 'PHOTO',
    label: 'Photo',
    preferredSessionType: 32769,
    sessionName: 'MIUI_BACK',
    aspect: '4:3',
    defaultScene: 'street',
    uiRules: [
      'Tous les objectifs arrière accessibles : 0.6x, 1x, 2x, 5x, 10x et Macro.',
      'Lorsque Macro est actif, seul le libellé Macro s’allume en ambre (jamais 1x).',
      'Rail de zoom continu logarithmique avec repères optiques.',
    ],
    miuiNote: 'Le palier 5x recadre l’ID 5 (3,79×) à 1,32× pour atteindre ~121 mm eq.',
  },
  {
    id: 'PRO',
    label: 'Pro',
    preferredSessionType: 32771,
    sessionName: 'MANUAL',
    aspect: '4:3',
    defaultScene: 'street',
    uiRules: [
      'Histogramme de luminance temps réel au-dessus des contrôles manuels.',
      'Boutons ISO, Vitesse (S), Mise au point (AF/MF), Balance des blancs (WB) et RAW/JPEG.',
      'RAW DNG et MF se désactivent automatiquement sur les capteurs non compatibles (ID 2 et 5).',
    ],
    miuiNote: 'Chaque capteur borne dynamiquement ses plages ISO et exposition.',
  },
  {
    id: 'VIDEO',
    label: 'Vidéo',
    preferredSessionType: 32772,
    sessionName: 'VIDEO',
    aspect: '16:9',
    defaultScene: 'street',
    uiRules: [
      'Cadrage 16:9 avec bandes noires fidèles au flux caméra.',
      'Tiroir inférieur : bascule résolution 4K / 1080p et stabilisation EIS.',
      'Déclencheur rouge avec minuteur REC 00:xx en enregistrement.',
    ],
    miuiNote: 'La sortie Macro est désactivée en vidéo pour garder une fluidité stable.',
  },
  {
    id: 'NIGHT',
    label: 'Nuit',
    preferredSessionType: 32778,
    sessionName: 'SUPER_NIGHT',
    aspect: '4:3',
    defaultScene: 'night',
    uiRules: [
      'Tente SUPER_NIGHT (32778) uniquement sur ID 0 ; les autres capteurs utilisent MIUI_BACK ou fusion multi-images.',
      'Traitement logiciel de relèvement des ombres si la session publique est active.',
    ],
    miuiNote: 'ID 0 profite de l’OIS et d’une sensibilité jusqu’à ISO 3200.',
  },
  {
    id: 'FILTERS',
    label: 'Filtres',
    preferredSessionType: 32769,
    sessionName: 'MIUI_BACK',
    aspect: '4:3',
    defaultScene: 'street',
    uiRules: [
      'Carrousel horizontal de 8 préréglages colorimétriques identiques à FilterPreset.',
      'Aperçu en direct appliqué directement sur le viseur modèle.',
    ],
    miuiNote: 'Les filtres s’appliquent aussi sur la photo enregistrée en galerie.',
  },
  {
    id: 'AI_CAM',
    label: 'AI Cam',
    preferredSessionType: 32769,
    sessionName: 'MIUI_BACK',
    aspect: '4:3',
    defaultScene: 'street',
    uiRules: [
      'Affiche la scène détectée (source HAL ou repli logiciel) sous la télémétrie en haut à gauche.',
      'Tous les objectifs et le mode Macro restent disponibles.',
    ],
    miuiNote: 'Le contraste et la saturation sont ajustés légèrement selon la scène.',
  },
];

export const SIM_FILTERS: SimFilterPreset[] = [
  { id: 'natural', label: 'Naturel', contrast: 1.0, saturation: 1.0, warmth: 0.0, tintGreen: 0.0, fade: 0.0, mono: false },
  { id: 'vivid', label: 'Éclatant', contrast: 1.12, saturation: 1.28, warmth: 0.03, tintGreen: 0.0, fade: 0.0, mono: false },
  { id: 'cinema', label: 'Cinéma', contrast: 1.18, saturation: 0.88, warmth: -0.06, tintGreen: 0.03, fade: 0.04, mono: false },
  { id: 'golden', label: 'Heure dorée', contrast: 1.08, saturation: 1.14, warmth: 0.14, tintGreen: -0.02, fade: 0.02, mono: false },
  { id: 'nordic', label: 'Nordique', contrast: 1.06, saturation: 0.78, warmth: -0.12, tintGreen: 0.04, fade: 0.05, mono: false },
  { id: 'mono', label: 'N&B Leica', contrast: 1.26, saturation: 0.0, warmth: 0.0, tintGreen: 0.0, fade: 0.02, mono: true },
  { id: 'kodak', label: 'Argentique', contrast: 1.15, saturation: 1.12, warmth: 0.09, tintGreen: 0.01, fade: 0.06, mono: false },
  { id: 'night_neon', label: 'Nocturne', contrast: 1.22, saturation: 1.2, warmth: -0.08, tintGreen: -0.04, fade: 0.0, mono: false },
];

export const SIM_SCENES: Record<SimSceneKey, { label: string; aiSceneName: string; aiSource: 'HAL' | 'App' }> = {
  street: { label: 'Rue & café (défaut)', aiSceneName: 'Architecture / Ville', aiSource: 'HAL' },
  portrait: { label: 'Portrait terrasse', aiSceneName: 'Portrait', aiSource: 'HAL' },
  macro: { label: 'Macro gouttes', aiSceneName: 'Fleur / Macro', aiSource: 'App' },
  selfie: { label: 'Selfie toit', aiSceneName: 'Portrait selfie', aiSource: 'App' },
  night: { label: 'Ruelle de nuit', aiSceneName: 'Nuit', aiSource: 'HAL' },
};

export const INITIAL_SIM_STATE: SimCameraState = {
  mode: 'PHOTO',
  isFrontCamera: false,
  zoomRatio: 1.0,
  activeLens: 'MAIN',
  hdrMode: 'AUTO',
  flashMode: 'OFF',
  portraitFNumber: 2.0,
  activeFilterId: 'natural',
  watermarkEnabled: true,
  gridEnabled: true,
  mirrorFront: true,
  video4k: true,
  eisEnabled: true,
  isRecording: false,
  recordingSeconds: 0,
  proParams: {
    autoIso: true,
    iso: 200,
    autoShutter: true,
    shutterNs: 8_333_333,
    autoFocus: true,
    focusDistance: 0,
    autoWb: true,
    wbKelvin: 5500,
    captureRaw: false,
  },
  selectedSceneOverride: null,
};

export function getModeSpec(mode: SimModeId): SimModeSpec {
  return SIM_MODES.find((m) => m.id === mode) ?? SIM_MODES[2];
}

export function computeNextModeState(current: SimCameraState, nextMode: SimModeId): SimCameraState {
  const nextZoom = current.isFrontCamera
    ? 1.0
    : nextMode === 'ULTRA_108MP'
      ? 1.0
      : nextMode === 'PORTRAIT'
        ? current.zoomRatio < 1.5 && current.activeLens !== 'MACRO'
          ? 1.0
          : 2.0
        : current.zoomRatio;

  const nextLens: SimLensKind = current.isFrontCamera
    ? 'FRONT'
    : nextMode === 'ULTRA_108MP'
      ? 'MAIN'
      : nextMode === 'PORTRAIT'
        ? nextZoom < 1.5
          ? 'MAIN'
          : 'TELE_2X'
        : nextMode === 'VIDEO' || nextMode === 'NIGHT'
          ? current.activeLens === 'MACRO'
            ? 'MAIN'
            : current.activeLens
          : current.activeLens;

  return {
    ...current,
    mode: nextMode,
    zoomRatio: nextZoom,
    activeLens: nextLens,
    isRecording: false,
    recordingSeconds: 0,
  };
}

export function resolveSimLens(state: SimCameraState): SimLensResolution {
  if (state.isFrontCamera) {
    return {
      cameraId: '1',
      lensKind: 'FRONT',
      lensLabel: 'Front',
      sensorName: 'Capteur Selfie (ID 1)',
      sessionType: state.mode === 'ULTRA_108MP' ? 36873 : 32773,
      pipelineLabel:
        state.mode === 'ULTRA_108MP' ? 'HAL session 36873 · 6560×4920' : 'HAL session 32773',
      equiv35mm: 25.38,
      focalMm: 3.85,
      aperture: 2.0,
      cropFactor: Number(Math.max(1, state.zoomRatio).toFixed(2)),
      resolutionLabel: state.mode === 'ULTRA_108MP' ? '6560×4920' : '3280×2464',
      isoRange: [100, 3200],
      supportsRaw: true,
      supportsAf: false,
      minFocusDistance: 0,
      hasOis: false,
    };
  }

  if (state.mode === 'ULTRA_108MP') {
    return {
      cameraId: '0',
      lensKind: 'MAIN',
      lensLabel: '1x',
      sensorName: 'Principal 108 MP (ID 0)',
      sessionType: 32775,
      pipelineLabel: 'HAL session 32775 · 12032×9024',
      equiv35mm: 24.24,
      focalMm: 6.74,
      aperture: 1.69,
      cropFactor: 1.0,
      resolutionLabel: '12032×9024',
      isoRange: [100, 3200],
      supportsRaw: true,
      supportsAf: true,
      minFocusDistance: 10,
      hasOis: true,
    };
  }

  if (state.activeLens === 'MACRO' && state.mode !== 'PORTRAIT' && state.mode !== 'VIDEO' && state.mode !== 'NIGHT') {
    return {
      cameraId: '4',
      lensKind: 'MACRO',
      lensLabel: 'Macro',
      sensorName: 'Macro dédié 2 cm (ID 4)',
      sessionType: 0,
      pipelineLabel: 'Camera2 Public',
      equiv35mm: 37.47,
      focalMm: 1.94,
      aperture: 2.4,
      cropFactor: 1.0,
      resolutionLabel: '1600×1200',
      isoRange: [100, 1600],
      supportsRaw: true,
      supportsAf: true,
      minFocusDistance: 50,
      hasOis: false,
    };
  }

  if (state.mode === 'PORTRAIT') {
    const is1x = state.zoomRatio < 1.5;
    if (is1x) {
      return {
        cameraId: '0',
        lensKind: 'MAIN',
        lensLabel: '1x',
        sensorName: 'Principal Groupe (ID 0)',
        sessionType: 32769,
        pipelineLabel: 'HAL session 32769',
        equiv35mm: 24.24,
        focalMm: 6.74,
        aperture: 1.69,
        cropFactor: 1.0,
        resolutionLabel: '4032×3024',
        isoRange: [100, 3200],
        supportsRaw: true,
        supportsAf: true,
        minFocusDistance: 10,
        hasOis: true,
      };
    }
    return {
      cameraId: '2',
      lensKind: 'TELE_2X',
      lensLabel: '2x',
      sensorName: 'Télé 2x Portrait (ID 2)',
      sessionType: 32769,
      pipelineLabel: 'HAL session 32769',
      equiv35mm: 50.04,
      focalMm: 8.16,
      aperture: 2.0,
      cropFactor: 1.0,
      resolutionLabel: '4032×3024',
      isoRange: [100, 1600],
      supportsRaw: false,
      supportsAf: true,
      minFocusDistance: 3.33,
      hasOis: false,
    };
  }

  const ratio = Math.min(10, Math.max(0.6, state.zoomRatio));
  const sessionType =
    state.mode === 'NIGHT'
      ? ratio >= 1.0 && ratio < 2.0
        ? 32778
        : 32769
      : state.mode === 'VIDEO'
        ? 32772
        : state.mode === 'PRO'
          ? 32771
          : 32769;

  if (ratio <= 0.99) {
    const crop = Math.max(1.0, ratio / SIM_OPTICAL_UW);
    return {
      cameraId: '3',
      lensKind: 'ULTRA_WIDE',
      lensLabel: '0.6x',
      sensorName: 'Ultra grand-angle (ID 3)',
      sessionType,
      pipelineLabel: `HAL session ${sessionType}`,
      equiv35mm: Number((15.7 * crop).toFixed(1)),
      focalMm: 2.35,
      aperture: 2.2,
      cropFactor: Number(crop.toFixed(2)),
      resolutionLabel: state.mode === 'VIDEO' ? (state.video4k ? '3840×2160' : '1920×1080') : '4032×3024',
      isoRange: [100, 1600],
      supportsRaw: true,
      supportsAf: true,
      minFocusDistance: 66.67,
      hasOis: false,
    };
  }

  if (ratio >= 3.7) {
    const crop = Math.max(1.0, ratio / SIM_OPTICAL_TELE_5X);
    return {
      cameraId: '5',
      lensKind: 'TELE_5X',
      lensLabel: '5x',
      sensorName: 'Téléobjectif 3,79× (ID 5)',
      sessionType,
      pipelineLabel: `HAL session ${sessionType}`,
      equiv35mm: Number((91.95 * crop).toFixed(1)),
      focalMm: 8.74,
      aperture: 2.0,
      cropFactor: Number(crop.toFixed(2)),
      resolutionLabel: state.mode === 'VIDEO' ? (state.video4k ? '3840×2160' : '1920×1080') : '3264×2448',
      isoRange: [100, 1600],
      supportsRaw: false,
      supportsAf: true,
      minFocusDistance: 2.0,
      hasOis: true,
    };
  }

  if (ratio >= 2.0) {
    const crop = Math.max(1.0, ratio / SIM_OPTICAL_TELE_2X);
    return {
      cameraId: '2',
      lensKind: 'TELE_2X',
      lensLabel: '2x',
      sensorName: 'Télé 2x (ID 2)',
      sessionType,
      pipelineLabel: `HAL session ${sessionType}`,
      equiv35mm: Number((50.04 * crop).toFixed(1)),
      focalMm: 8.16,
      aperture: 2.0,
      cropFactor: Number(crop.toFixed(2)),
      resolutionLabel: state.mode === 'VIDEO' ? (state.video4k ? '3840×2160' : '1920×1080') : '4032×3024',
      isoRange: [100, 1600],
      supportsRaw: false,
      supportsAf: true,
      minFocusDistance: 3.33,
      hasOis: false,
    };
  }

  return {
    cameraId: '0',
    lensKind: 'MAIN',
    lensLabel: '1x',
    sensorName: 'Principal (ID 0)',
    sessionType,
    pipelineLabel: `HAL session ${sessionType}`,
    equiv35mm: Number((24.24 * ratio).toFixed(1)),
    focalMm: 6.74,
    aperture: 1.69,
    cropFactor: Number(ratio.toFixed(2)),
    resolutionLabel: state.mode === 'VIDEO' ? (state.video4k ? '3840×2160' : '1920×1080') : '4032×3024',
    isoRange: [100, 3200],
    supportsRaw: true,
    supportsAf: true,
    minFocusDistance: 10,
    hasOis: true,
  };
}

export function resolveActiveScene(state: SimCameraState): SimSceneKey {
  if (state.selectedSceneOverride) return state.selectedSceneOverride;
  if (state.isFrontCamera) return 'selfie';
  if (state.activeLens === 'MACRO' && state.mode !== 'ULTRA_108MP' && state.mode !== 'PORTRAIT' && state.mode !== 'VIDEO' && state.mode !== 'NIGHT') {
    return 'macro';
  }
  return getModeSpec(state.mode).defaultScene;
}

/**
 * Visual zoom scaling mapped comfortably on the fixed sample photo so 0.6x shows
 * the full wide frame and 10x frames the distant architectural tower clearly.
 */
export function computeSimVisualScale(zoomRatio: number, isMacro: boolean, isPortrait: boolean): number {
  if (isMacro) return 1.0;
  if (isPortrait) return zoomRatio < 1.5 ? 1.0 : 1.38;
  const z = Math.min(10, Math.max(0.6, zoomRatio));
  if (z <= 0.6) return 1.0;
  return Number((1.0 + Math.pow((z - 0.6) / 9.4, 0.72) * 3.8).toFixed(3));
}

export function formatShutterLabel(shutterNs: number): string {
  if (shutterNs >= 1_000_000_000) {
    return `${(shutterNs / 1_000_000_000).toFixed(1)}s`;
  }
  const denom = Math.max(1, Math.round(1_000_000_000 / Math.max(1, shutterNs)));
  return `1/${denom}s`;
}

export function computeSimCssFilter(state: SimCameraState): string {
  const parts: string[] = [];
  const preset = SIM_FILTERS.find((f) => f.id === state.activeFilterId) ?? SIM_FILTERS[0];

  if (state.mode === 'FILTERS' || preset.id !== 'natural') {
    if (preset.mono) {
      parts.push('grayscale(1)');
    } else if (preset.saturation !== 1) {
      parts.push(`saturate(${preset.saturation.toFixed(2)})`);
    }
    if (preset.contrast !== 1) {
      parts.push(`contrast(${preset.contrast.toFixed(2)})`);
    }
    if (preset.warmth > 0.01) {
      parts.push(`sepia(${(preset.warmth * 1.15).toFixed(2)})`);
    } else if (preset.warmth < -0.01) {
      parts.push(`hue-rotate(${Math.round(preset.warmth * 95)}deg)`);
    }
    if (preset.fade > 0.01) {
      parts.push(`brightness(${(1 + preset.fade * 0.6).toFixed(2)})`);
    }
  }

  if (state.mode === 'AI_CAM') {
    parts.push('contrast(1.06)', 'saturate(1.12)');
  }

  if (state.mode === 'NIGHT') {
    parts.push('brightness(1.08)', 'contrast(1.04)');
  }

  if (state.mode === 'PRO') {
    const p = state.proParams;
    let bright = 1.0;
    if (!p.autoIso) {
      bright *= 0.65 + (Math.log(Math.max(100, p.iso) / 100) / Math.log(32)) * 0.9;
    }
    if (!p.autoShutter) {
      bright *= 0.65 + (Math.log(Math.max(100_000, p.shutterNs) / 100_000) / Math.log(100_000)) * 0.85;
    }
    bright = Math.min(1.65, Math.max(0.45, bright));
    if (Math.abs(bright - 1) > 0.02) {
      parts.push(`brightness(${bright.toFixed(2)})`);
    }
    if (!p.autoWb) {
      const delta = (p.wbKelvin - 5500) / 3000;
      if (delta > 0.04) parts.push(`sepia(${Math.min(0.45, delta * 0.42).toFixed(2)})`);
      if (delta < -0.04) parts.push(`hue-rotate(${Math.round(delta * 26)}deg)`);
    }
    if (!p.autoFocus && p.focusDistance > 2.5) {
      parts.push(`blur(${Math.min(5, (p.focusDistance - 2.5) * 0.65).toFixed(2)}px)`);
    }
  }

  return parts.length > 0 ? parts.join(' ') : 'none';
}
