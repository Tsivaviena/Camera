import { useEffect, useMemo, useRef, useState } from 'react';
import {
  Camera,
  Flashlight,
  Grid3x3,
  Info,
  RefreshCw,
  Square,
  Wifi,
  Zap,
  ZapOff,
  X,
} from 'lucide-react';
import streetImg from '../assets/images/sim_scene_street_1798800328466.jpg';
import portraitImg from '../assets/images/sim_scene_portrait_1798800327866.jpg';
import macroImg from '../assets/images/sim_scene_macro_1798800329456.jpg';
import selfieImg from '../assets/images/sim_scene_selfie_1798800328107.jpg';
import nightImg from '../assets/images/sim_scene_night_1798800329501.jpg';
import {
  INITIAL_SIM_STATE,
  SIM_FILTERS,
  SIM_MODES,
  SIM_SCENES,
  computeNextModeState,
  computeSimCssFilter,
  computeSimVisualScale,
  formatShutterLabel,
  getModeSpec,
  resolveActiveScene,
  resolveSimLens,
  type SimCameraState,
  type SimModeId,
  type SimSceneKey,
} from '../utils/cameraSim';
import { PhoneDiagnosticOverlay } from './PhoneDiagnosticOverlay';

const SCENE_ASSETS: Record<SimSceneKey, { src: string; alt: string; origin: string }> = {
  street: {
    src: streetImg,
    alt: 'Scène modèle rue européenne ensoleillée avec café et tour de l’horloge',
    origin: '58% 36%',
  },
  portrait: {
    src: portraitImg,
    alt: 'Scène modèle portrait naturel en terrasse au coucher du soleil',
    origin: '50% 35%',
  },
  macro: {
    src: macroImg,
    alt: 'Scène modèle macro gouttes de rosée sur feuille verte et étamines',
    origin: '52% 48%',
  },
  selfie: {
    src: selfieImg,
    alt: 'Scène modèle selfie urbain sur toit terrasse',
    origin: '50% 38%',
  },
  night: {
    src: nightImg,
    alt: 'Scène modèle ruelle pavée de nuit avec lanternes et reflets',
    origin: '50% 45%',
  },
};

interface SimulatedShot {
  id: number;
  modeLabel: string;
  lensLabel: string;
  cameraId: string;
  resolution: string;
  focalMm: number;
  aperture: number;
  watermark: boolean;
  sceneKey: SimSceneKey;
  cssFilter: string;
  scale: number;
  origin: string;
  mirrored: boolean;
  capturedAt: string;
  isoText: string;
}

type ProParamTab = 'ISO' | 'S' | 'MF' | 'WB';

function SimHistogramCanvas({ seed, brightnessBoost }: { seed: SimSceneKey; brightnessBoost: number }) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext('2d');
    if (!ctx) return;
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    const bins = 32;
    const center = seed === 'night' ? 8 : seed === 'macro' ? 12 : seed === 'portrait' ? 19 : 16;
    const shift = Math.round((brightnessBoost - 1) * 8);
    const barW = w / bins;

    for (let i = 0; i < bins; i++) {
      const dist = i - (center + shift);
      const wave =
        Math.exp(-(dist * dist) / 48) * 0.8 +
        Math.exp(-((i - (center - 6 + shift)) ** 2) / 18) * 0.35 +
        Math.sin(i * 1.4) * 0.08 +
        0.08;
      const val = Math.max(0.08, Math.min(1, wave));
      const bh = h * val;
      ctx.fillStyle = 'rgba(229, 160, 50, 0.78)';
      ctx.fillRect(i * barW + 1, h - bh, Math.max(1, barW - 2), bh);
    }
  }, [seed, brightnessBoost]);

  return (
    <canvas
      ref={canvasRef}
      width={280}
      height={28}
      className="w-full h-7 rounded bg-[#0B0D10]"
      aria-label="Histogramme de luminance simulé"
    />
  );
}

export function CameraSimulatorView() {
  const [sim, setSim] = useState<SimCameraState>(INITIAL_SIM_STATE);
  const [selectedProTab, setSelectedProTab] = useState<ProParamTab>('ISO');
  const [showDiag, setShowDiag] = useState(false);
  const [toast, setToast] = useState<string | null>(null);
  const [shutterFlash, setShutterFlash] = useState(false);
  const [shots, setShots] = useState<SimulatedShot[]>([]);
  const [previewShot, setPreviewShot] = useState<SimulatedShot | null>(null);
  const [imgErrorMap, setImgErrorMap] = useState<Record<string, boolean>>({});
  const nextShotId = useRef(1);
  const zoomTrackRef = useRef<HTMLDivElement | null>(null);
  const toastTimerRef = useRef<number | null>(null);

  const modeSpec = getModeSpec(sim.mode);
  const activeLens = resolveSimLens(sim);
  const activeSceneKey = resolveActiveScene(sim);
  const sceneAsset = SCENE_ASSETS[activeSceneKey];
  const isMacroActive = activeLens.lensKind === 'MACRO';
  const isPortraitMode = sim.mode === 'PORTRAIT' && !sim.isFrontCamera;
  const is108MpRear = sim.mode === 'ULTRA_108MP' && !sim.isFrontCamera;
  const visualScale = computeSimVisualScale(sim.zoomRatio, isMacroActive, isPortraitMode);
  const cssFilter = computeSimCssFilter(sim);
  const isMirrored = sim.isFrontCamera && sim.mirrorFront;
  const bokehStrength = Math.max(0, Math.min(1, (16 - sim.portraitFNumber) / 14.6));
  const bokehBlurPx = isPortraitMode ? Number((bokehStrength * 9).toFixed(1)) : 0;

  useEffect(() => {
    if (!sim.isRecording) return;
    const id = window.setInterval(() => {
      setSim((cur) =>
        cur.isRecording ? { ...cur, recordingSeconds: cur.recordingSeconds + 1 } : cur
      );
    }, 1000);
    return () => window.clearInterval(id);
  }, [sim.isRecording]);

  useEffect(() => {
    return () => {
      if (toastTimerRef.current !== null) window.clearTimeout(toastTimerRef.current);
    };
  }, []);

  const showToast = (msg: string) => {
    setToast(msg);
    if (toastTimerRef.current !== null) window.clearTimeout(toastTimerRef.current);
    toastTimerRef.current = window.setTimeout(() => setToast(null), 2600);
  };

  const handleSelectMode = (mode: SimModeId) => {
    setSim((cur) => computeNextModeState(cur, mode));
    setShowDiag(false);
    setToast(null);
  };

  const handleSelectZoom = (ratio: number) => {
    setSim((cur) => {
      if (cur.isFrontCamera) {
        return { ...cur, zoomRatio: Math.min(3.0, Math.max(1.0, ratio)) };
      }
      if (cur.mode === 'ULTRA_108MP') return cur;
      if (cur.mode === 'PORTRAIT') {
        const snapped = ratio < 1.5 ? 1.0 : 2.0;
        return { ...cur, zoomRatio: snapped, activeLens: snapped < 1.5 ? 'MAIN' : 'TELE_2X' };
      }
      const clamped = Math.min(10, Math.max(0.6, ratio));
      const lens =
        clamped <= 0.99
          ? 'ULTRA_WIDE'
          : clamped >= 3.7
            ? 'TELE_5X'
            : clamped >= 2.0
              ? 'TELE_2X'
              : 'MAIN';
      return { ...cur, zoomRatio: Number(clamped.toFixed(1)), activeLens: lens };
    });
  };

  const handleSelectMacro = () => {
    setSim((cur) => {
      if (cur.mode === 'ULTRA_108MP' || cur.mode === 'PORTRAIT' || cur.mode === 'VIDEO' || cur.mode === 'NIGHT') {
        return cur;
      }
      return {
        ...cur,
        isFrontCamera: false,
        activeLens: 'MACRO',
        zoomRatio: 1.0,
      };
    });
  };

  const handleToggleFront = () => {
    setSim((cur) => ({
      ...cur,
      isFrontCamera: !cur.isFrontCamera,
      zoomRatio: 1.0,
      activeLens: !cur.isFrontCamera ? 'FRONT' : 'MAIN',
      isRecording: false,
      recordingSeconds: 0,
    }));
  };

  const handleShutter = () => {
    if (sim.mode === 'VIDEO') {
      if (sim.isRecording) {
        const secs = sim.recordingSeconds;
        setSim((cur) => ({ ...cur, isRecording: false, recordingSeconds: 0 }));
        showToast(`Vidéo simulée enregistrée · ${secs}s · ${sim.video4k ? '4K' : '1080p'}`);
      } else {
        setSim((cur) => ({ ...cur, isRecording: true, recordingSeconds: 0 }));
        showToast(`Enregistrement démarré · ${sim.video4k ? '4K' : '1080p'}`);
      }
      return;
    }

    setShutterFlash(true);
    window.setTimeout(() => setShutterFlash(false), 180);

    const shot: SimulatedShot = {
      id: nextShotId.current++,
      modeLabel: modeSpec.label,
      lensLabel: activeLens.lensLabel,
      cameraId: activeLens.cameraId,
      resolution: activeLens.resolutionLabel,
      focalMm: activeLens.focalMm,
      aperture: activeLens.aperture,
      watermark: sim.watermarkEnabled && !is108MpRear,
      sceneKey: activeSceneKey,
      cssFilter,
      scale: visualScale,
      origin: sceneAsset.origin,
      mirrored: isMirrored,
      capturedAt: new Date().toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit', second: '2-digit' }),
      isoText: sim.mode === 'PRO' && !sim.proParams.autoIso ? `ISO ${sim.proParams.iso}` : 'Auto',
    };
    setShots((prev) => [shot, ...prev].slice(0, 8));
    const note = is108MpRear && sim.watermarkEnabled ? ' (filigrane ignoré en 108 MP)' : '';
    showToast(`Enregistré (simulé) · ${modeSpec.label} · ${activeLens.resolutionLabel}${note}`);
  };

  const updateZoomFromPointer = (clientX: number) => {
    const el = zoomTrackRef.current;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    const t = Math.max(0, Math.min(1, (clientX - rect.left) / Math.max(1, rect.width)));
    const minLog = Math.log(0.6);
    const maxLog = Math.log(10);
    const z = Math.exp(minLog + t * (maxLog - minLog));
    handleSelectZoom(z);
  };

  const zoomSliderPct = useMemo(() => {
    const minLog = Math.log(0.6);
    const maxLog = Math.log(10);
    const z = Math.max(0.6, Math.min(10, sim.zoomRatio));
    return ((Math.log(z) - minLog) / (maxLog - minLog)) * 100;
  }, [sim.zoomRatio]);

  const stopPct = (stop: number) => {
    const minLog = Math.log(0.6);
    const maxLog = Math.log(10);
    return ((Math.log(stop) - minLog) / (maxLog - minLog)) * 100;
  };

  const canManualFocus = activeLens.supportsAf && activeLens.minFocusDistance > 0;
  const isoMin = activeLens.isoRange[0];
  const isoMax = activeLens.isoRange[1];
  const proBrightnessBoost = sim.proParams.autoIso ? 1.0 : 0.7 + (sim.proParams.iso / Math.max(1, isoMax)) * 0.7;

  const zoomStops = isPortraitMode ? [1.0, 2.0] : [0.6, 1.0, 2.0, 5.0, 10.0];
  const mins = Math.floor(sim.recordingSeconds / 60);
  const secs = sim.recordingSeconds % 60;
  const recLabel = `REC ${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')} · ${sim.video4k ? '4K' : '1080p'}`;

  return (
    <section
      className="grid grid-cols-1 lg:grid-cols-12 gap-8 lg:gap-10 items-start"
      aria-label="Simulateur interactif de l’interface TucanaCam"
    >
      {/* Left Anchor: Authentic Smartphone UI Mockup */}
      <div className="lg:col-span-5 flex flex-col items-center">
        <div
          className="relative w-full max-w-[368px] h-[732px] flex flex-col rounded-[34px] bg-[#060709] border-[6px] border-[#1F242D] shadow-2xl shadow-black/60 overflow-hidden select-none"
          data-testid="phone-simulator-frame"
        >
          {/* Phone status bar */}
          <div className="h-7 px-5 bg-[#0B0D10] flex items-center justify-between text-[11px] font-medium text-neutral-200 tabular-nums">
            <span>14:41</span>
            <div className="flex items-center gap-2 text-[10px] text-neutral-300">
              <Wifi className="w-3.5 h-3.5" aria-hidden="true" />
              <span>5G</span>
              <span className="border border-neutral-500 rounded-[3px] px-1 leading-[13px] text-[9px]">
                84
              </span>
            </div>
          </div>

          {/* TopControlBar (mirrors CameraScreen.kt) */}
          <div className="bg-[#0B0D10] px-2 py-1.5 flex items-center justify-between border-b border-white/[0.04]">
            <button
              type="button"
              onClick={() =>
                setSim((cur) => ({
                  ...cur,
                  flashMode:
                    cur.flashMode === 'OFF'
                      ? 'AUTO'
                      : cur.flashMode === 'AUTO'
                        ? 'ON'
                        : cur.flashMode === 'ON'
                          ? 'TORCH'
                          : 'OFF',
                }))
              }
              aria-label={`Flash : ${sim.flashMode}`}
              className="w-10 h-10 flex items-center justify-center rounded-full hover:bg-white/[0.06] transition-colors"
            >
              {sim.flashMode === 'OFF' ? (
                <ZapOff className="w-[18px] h-[18px] text-neutral-400" />
              ) : sim.flashMode === 'TORCH' ? (
                <Flashlight className="w-[18px] h-[18px] text-[#E5A032]" />
              ) : (
                <Zap className="w-[18px] h-[18px] text-[#E5A032]" />
              )}
            </button>

            <button
              type="button"
              onClick={() =>
                setSim((cur) => ({
                  ...cur,
                  hdrMode: cur.hdrMode === 'OFF' ? 'AUTO' : cur.hdrMode === 'AUTO' ? 'ON' : 'OFF',
                }))
              }
              aria-label={`HDR : ${sim.hdrMode}`}
              className={`min-w-[44px] h-10 px-2 text-[11px] font-semibold tracking-tight rounded-md hover:bg-white/[0.06] transition-colors ${
                sim.hdrMode === 'OFF' ? 'text-neutral-400' : 'text-[#E5A032]'
              }`}
            >
              HDR {sim.hdrMode === 'OFF' ? 'Off' : sim.hdrMode === 'AUTO' ? 'A' : 'On'}
            </button>

            <button
              type="button"
              onClick={() => setSim((cur) => ({ ...cur, watermarkEnabled: !cur.watermarkEnabled }))}
              className={`min-w-[44px] h-10 px-2 text-[11px] font-semibold rounded-md hover:bg-white/[0.06] transition-colors whitespace-nowrap ${
                sim.watermarkEnabled ? 'text-[#E5A032]' : 'text-neutral-400'
              }`}
            >
              {sim.watermarkEnabled ? 'WM On' : 'WM Off'}
            </button>

            <button
              type="button"
              onClick={() => setSim((cur) => ({ ...cur, gridEnabled: !cur.gridEnabled }))}
              aria-label="Afficher la grille"
              className="w-10 h-10 flex items-center justify-center rounded-full hover:bg-white/[0.06] transition-colors"
            >
              <Grid3x3
                className={`w-[18px] h-[18px] ${
                  sim.gridEnabled ? 'text-[#E5A032]' : 'text-neutral-400'
                }`}
              />
            </button>

            <button
              type="button"
              onClick={() => setShowDiag(true)}
              aria-label="Ouvrir le diagnostic HAL simulé"
              className="w-10 h-10 flex items-center justify-center rounded-full hover:bg-white/[0.06] transition-colors"
            >
              <Info className="w-[18px] h-[18px] text-neutral-100" />
            </button>
          </div>

          {/* Viewfinder container (exact weight(1f) flex area with 4:3 or 16:9 letterbox in black) */}
          <div className="relative flex-1 min-h-0 w-full bg-black flex items-center justify-center overflow-hidden">
            <div
              className={`relative overflow-hidden transition-all duration-200 ${
                sim.mode === 'VIDEO' ? 'w-full aspect-[16/9]' : 'w-full h-full'
              }`}
            >
              {!imgErrorMap[activeSceneKey] ? (
                <>
                  {/* Base crisp model photograph */}
                  <img
                    src={sceneAsset.src}
                    alt={sceneAsset.alt}
                    referrerPolicy="no-referrer"
                    onError={() =>
                      setImgErrorMap((cur) => ({ ...cur, [activeSceneKey]: true }))
                    }
                    className="w-full h-full object-cover transition-transform duration-200 ease-out"
                    style={{
                      transform: `scale(${visualScale})${isMirrored ? ' scaleX(-1)' : ''}`,
                      transformOrigin: sceneAsset.origin,
                      filter: cssFilter,
                    }}
                  />

                  {/* Portrait mode radial bokeh simulation layer */}
                  {isPortraitMode && bokehBlurPx > 0.3 && (
                    <img
                      src={sceneAsset.src}
                      alt=""
                      aria-hidden="true"
                      referrerPolicy="no-referrer"
                      className="absolute inset-0 w-full h-full object-cover pointer-events-none transition-opacity duration-200"
                      style={{
                        transform: `scale(${visualScale})`,
                        transformOrigin: sceneAsset.origin,
                        filter: `${cssFilter === 'none' ? '' : `${cssFilter} `}blur(${bokehBlurPx}px)`,
                        WebkitMaskImage:
                          'radial-gradient(ellipse 38% 44% at 50% 40%, transparent 45%, black 100%)',
                        maskImage:
                          'radial-gradient(ellipse 38% 44% at 50% 40%, transparent 45%, black 100%)',
                      }}
                    />
                  )}
                </>
              ) : (
                <div className="w-full h-full bg-gradient-to-br from-[#171C24] to-[#0B0D10] flex flex-col items-center justify-center gap-2 text-neutral-400">
                  <Camera className="w-8 h-8" />
                  <span className="text-xs">{SIM_SCENES[activeSceneKey].label}</span>
                </div>
              )}

              {/* Rule of thirds grid */}
              {sim.gridEnabled && (
                <svg
                  className="absolute inset-0 w-full h-full pointer-events-none"
                  viewBox="0 0 100 100"
                  preserveAspectRatio="none"
                  aria-hidden="true"
                >
                  <line x1="33.33" y1="0" x2="33.33" y2="100" stroke="rgba(255,255,255,0.22)" strokeWidth="0.35" />
                  <line x1="66.66" y1="0" x2="66.66" y2="100" stroke="rgba(255,255,255,0.22)" strokeWidth="0.35" />
                  <line x1="0" y1="33.33" x2="100" y2="33.33" stroke="rgba(255,255,255,0.22)" strokeWidth="0.35" />
                  <line x1="0" y1="66.66" x2="100" y2="66.66" stroke="rgba(255,255,255,0.22)" strokeWidth="0.35" />
                </svg>
              )}
            </div>

            {/* Pipeline readout overlay (top-left, exact Android structure) */}
            <div className="absolute top-2.5 left-2.5 right-2.5 flex flex-col items-start gap-1.5 pointer-events-none">
              <div
                className="bg-black/65 backdrop-blur-sm text-neutral-100 text-[10px] font-mono tabular-nums px-2 py-1 rounded max-w-full truncate"
                data-testid="sim-pipeline-readout"
              >
                {activeLens.lensLabel} · ID {activeLens.cameraId} · {activeLens.pipelineLabel}
              </div>

              {sim.mode === 'AI_CAM' && (
                <div className="bg-black/70 text-[#E5A032] text-[10px] font-mono px-2 py-0.5 rounded">
                  AI ({SIM_SCENES[activeSceneKey].aiSource}): {SIM_SCENES[activeSceneKey].aiSceneName}
                </div>
              )}

              {sim.isRecording && (
                <div className="bg-[#DC2626] text-white text-[10px] font-mono tabular-nums px-2 py-0.5 rounded font-semibold">
                  {recLabel}
                </div>
              )}
            </div>

            {/* Shutter feedback flash */}
            {shutterFlash && (
              <div
                className="absolute inset-0 bg-white/75 pointer-events-none transition-opacity"
                aria-hidden="true"
              />
            )}

            {/* Toast feedback */}
            {toast && (
              <button
                type="button"
                onClick={() => setToast(null)}
                className={`absolute left-3 right-3 mx-auto w-fit max-w-[92%] bg-[#14181F]/92 text-neutral-100 text-[11px] px-3 py-1.5 rounded-lg border border-white/[0.1] shadow-lg text-center ${
                  is108MpRear || isPortraitMode ? 'bottom-[56px]' : 'bottom-[94px]'
                }`}
              >
                {toast}
              </button>
            )}

            {/* Mode-aware Zoom / Lens Control Strip */}
            {!sim.isFrontCamera && (
              <div className="absolute bottom-2.5 left-0 right-0 flex flex-col items-center gap-1.5 px-2">
                {is108MpRear ? (
                  <div
                    className="bg-[#0B0D10]/75 backdrop-blur-sm text-[#E5A032] text-[10px] font-mono px-3.5 py-1.5 rounded-full"
                    data-testid="sim-108mp-lock"
                  >
                    108 MP natif · Capteur principal 1x (ID 0)
                  </div>
                ) : (
                  <>
                    <div
                      className="flex items-center gap-1 bg-[#0B0D10]/75 backdrop-blur-sm rounded-full px-2 py-1"
                      role="group"
                      aria-label="Sélection d’objectif"
                    >
                      {zoomStops.map((stop) => {
                        const selected = !isMacroActive && Math.abs(sim.zoomRatio - stop) < 0.25;
                        const label = Number.isInteger(stop) ? `${stop}x` : `${stop}x`;
                        return (
                          <button
                            key={stop}
                            type="button"
                            onClick={() => handleSelectZoom(stop)}
                            className={`px-2 py-1 text-[11px] font-mono tabular-nums rounded-full transition-colors whitespace-nowrap ${
                              selected
                                ? 'text-[#E5A032] font-bold'
                                : 'text-neutral-100 hover:text-white'
                            }`}
                          >
                            {label}
                          </button>
                        );
                      })}

                      {!isPortraitMode && sim.mode !== 'VIDEO' && sim.mode !== 'NIGHT' && (
                        <button
                          type="button"
                          onClick={handleSelectMacro}
                          className={`px-2 py-1 text-[10px] rounded-full transition-colors whitespace-nowrap ${
                            isMacroActive
                              ? 'text-[#E5A032] font-bold'
                              : 'text-neutral-400 hover:text-neutral-200'
                          }`}
                        >
                          Macro
                        </button>
                      )}
                    </div>

                    {isMacroActive ? (
                      <div className="bg-[#0B0D10]/70 text-[#E5A032] text-[10px] font-mono px-2.5 py-0.5 rounded-full">
                        Macro dédié · Distance ~2 cm · 2 MP (ID 4)
                      </div>
                    ) : !isPortraitMode ? (
                      <div className="w-[78%] flex items-center gap-2 bg-[#0B0D10]/65 backdrop-blur-sm rounded-xl px-2.5 py-1">
                        <span className="text-[10px] font-mono tabular-nums text-[#E5A032] w-8 shrink-0">
                          {sim.zoomRatio.toFixed(1)}x
                        </span>
                        <div
                          ref={zoomTrackRef}
                          onPointerDown={(e) => {
                            e.currentTarget.setPointerCapture(e.pointerId);
                            updateZoomFromPointer(e.clientX);
                          }}
                          onPointerMove={(e) => {
                            if (e.buttons === 1) updateZoomFromPointer(e.clientX);
                          }}
                          className="relative flex-1 h-6 flex items-center cursor-pointer touch-none"
                          aria-label="Rail de zoom continu"
                        >
                          <div className="w-full h-[2px] bg-white/35 rounded-full relative">
                            <div
                              className="h-[2.5px] bg-[#E5A032] rounded-full absolute top-0 left-0"
                              style={{ width: `${zoomSliderPct}%` }}
                            />
                            {zoomStops.map((s) => {
                              const p = stopPct(s);
                              return (
                                <span
                                  key={s}
                                  className={`absolute top-1/2 -translate-y-1/2 -translate-x-1/2 w-1.5 h-1.5 rounded-full ${
                                    p <= zoomSliderPct ? 'bg-[#E5A032]' : 'bg-white/60'
                                  }`}
                                  style={{ left: `${p}%` }}
                                />
                              );
                            })}
                            <span
                              className="absolute top-1/2 -translate-y-1/2 -translate-x-1/2 w-3.5 h-3.5 rounded-full bg-[#E5A032] ring-2 ring-black"
                              style={{ left: `${zoomSliderPct}%` }}
                            />
                          </div>
                        </div>
                      </div>
                    ) : null}
                  </>
                )}
              </div>
            )}

            {/* Diagnostic modal overlay */}
            {showDiag && (
              <PhoneDiagnosticOverlay
                activeLens={activeLens}
                modeName={modeSpec.label}
                onClose={() => setShowDiag(false)}
              />
            )}
          </div>

          {/* ModeParameterPanel (contextual drawer mirroring CameraScreen.kt) */}
          {sim.mode === 'PORTRAIT' && (
            <div className="bg-[#12161C] px-4 py-2.5 flex items-center gap-3 border-t border-white/[0.05]">
              <span className="text-[11px] font-mono tabular-nums text-[#E5A032] w-20 shrink-0">
                Bokeh f/{sim.portraitFNumber.toFixed(1)}
              </span>
              <input
                type="range"
                min={1.4}
                max={16}
                step={0.2}
                value={sim.portraitFNumber}
                onChange={(e) =>
                  setSim((cur) => ({ ...cur, portraitFNumber: parseFloat(e.target.value) }))
                }
                aria-label="Ouverture bokeh Portrait"
                className="flex-1 accent-[#E5A032] h-1 bg-neutral-700 rounded cursor-pointer"
              />
            </div>
          )}

          {sim.mode === 'FILTERS' && (
            <div className="bg-[#12161C] py-2 px-3 flex items-center gap-2 overflow-x-auto border-t border-white/[0.05]">
              {SIM_FILTERS.map((preset) => {
                const active = sim.activeFilterId === preset.id;
                return (
                  <button
                    key={preset.id}
                    type="button"
                    onClick={() => setSim((cur) => ({ ...cur, activeFilterId: preset.id }))}
                    className={`px-2.5 py-1 text-[11px] rounded-md whitespace-nowrap shrink-0 transition-colors ${
                      active
                        ? 'bg-[#E5A032] text-[#0B0D10] font-semibold'
                        : 'bg-[#1B212A] text-neutral-200 hover:bg-[#242C38]'
                    }`}
                  >
                    {preset.label}
                  </button>
                );
              })}
            </div>
          )}

          {sim.mode === 'VIDEO' && (
            <div className="bg-[#12161C] px-4 py-2 flex items-center justify-evenly border-t border-white/[0.05]">
              <button
                type="button"
                onClick={() => setSim((cur) => ({ ...cur, video4k: !cur.video4k }))}
                className="text-[11px] font-medium text-[#E5A032] py-1 px-2 hover:bg-white/[0.05] rounded"
              >
                Résolution : {sim.video4k ? '4K' : '1080p'}
              </button>
              <button
                type="button"
                onClick={() => setSim((cur) => ({ ...cur, eisEnabled: !cur.eisEnabled }))}
                className={`text-[11px] font-medium py-1 px-2 hover:bg-white/[0.05] rounded ${
                  sim.eisEnabled ? 'text-[#E5A032]' : 'text-neutral-400'
                }`}
              >
                EIS : {sim.eisEnabled ? 'Activé' : 'Désactivé'}
              </button>
            </div>
          )}

          {sim.mode === 'PRO' && (
            <div className="bg-[#12161C] px-3 py-2 space-y-1.5 border-t border-white/[0.05]">
              <SimHistogramCanvas seed={activeSceneKey} brightnessBoost={proBrightnessBoost} />
              <div className="flex items-center justify-between text-[10px] font-mono tabular-nums pt-0.5">
                <button
                  type="button"
                  onClick={() => {
                    if (selectedProTab === 'ISO' || sim.proParams.autoIso) {
                      setSim((cur) => ({
                        ...cur,
                        proParams: { ...cur.proParams, autoIso: !cur.proParams.autoIso },
                      }));
                    }
                    setSelectedProTab('ISO');
                  }}
                  className={
                    selectedProTab === 'ISO' && !sim.proParams.autoIso
                      ? 'text-[#E5A032] font-semibold'
                      : 'text-neutral-200'
                  }
                >
                  {sim.proParams.autoIso ? 'ISO Auto' : `ISO ${sim.proParams.iso}`}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    if (selectedProTab === 'S' || sim.proParams.autoShutter) {
                      setSim((cur) => ({
                        ...cur,
                        proParams: { ...cur.proParams, autoShutter: !cur.proParams.autoShutter },
                      }));
                    }
                    setSelectedProTab('S');
                  }}
                  className={
                    selectedProTab === 'S' && !sim.proParams.autoShutter
                      ? 'text-[#E5A032] font-semibold'
                      : 'text-neutral-200'
                  }
                >
                  {sim.proParams.autoShutter ? 'S Auto' : formatShutterLabel(sim.proParams.shutterNs)}
                </button>
                {canManualFocus && (
                  <button
                    type="button"
                    onClick={() => {
                      if (selectedProTab === 'MF' || sim.proParams.autoFocus) {
                        setSim((cur) => ({
                          ...cur,
                          proParams: { ...cur.proParams, autoFocus: !cur.proParams.autoFocus },
                        }));
                      }
                      setSelectedProTab('MF');
                    }}
                    className={
                      selectedProTab === 'MF' && !sim.proParams.autoFocus
                        ? 'text-[#E5A032] font-semibold'
                        : 'text-neutral-200'
                    }
                  >
                    {sim.proParams.autoFocus ? 'AF' : `MF ${sim.proParams.focusDistance.toFixed(1)}d`}
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => {
                    if (selectedProTab === 'WB' || sim.proParams.autoWb) {
                      setSim((cur) => ({
                        ...cur,
                        proParams: { ...cur.proParams, autoWb: !cur.proParams.autoWb },
                      }));
                    }
                    setSelectedProTab('WB');
                  }}
                  className={
                    selectedProTab === 'WB' && !sim.proParams.autoWb
                      ? 'text-[#E5A032] font-semibold'
                      : 'text-neutral-200'
                  }
                >
                  {sim.proParams.autoWb ? 'WB Auto' : `${sim.proParams.wbKelvin}K`}
                </button>
                <button
                  type="button"
                  disabled={!activeLens.supportsRaw}
                  onClick={() =>
                    setSim((cur) => ({
                      ...cur,
                      proParams: { ...cur.proParams, captureRaw: !cur.proParams.captureRaw },
                    }))
                  }
                  className={
                    !activeLens.supportsRaw
                      ? 'text-neutral-600 cursor-not-allowed'
                      : sim.proParams.captureRaw
                        ? 'text-[#E5A032] font-semibold'
                        : 'text-neutral-400'
                  }
                >
                  {!activeLens.supportsRaw ? 'RAW N/A' : sim.proParams.captureRaw ? 'RAW On' : 'JPEG'}
                </button>
              </div>

              {selectedProTab === 'ISO' && !sim.proParams.autoIso && (
                <input
                  type="range"
                  min={isoMin}
                  max={isoMax}
                  step={50}
                  value={Math.min(isoMax, Math.max(isoMin, sim.proParams.iso))}
                  onChange={(e) =>
                    setSim((cur) => ({
                      ...cur,
                      proParams: { ...cur.proParams, iso: parseInt(e.target.value, 10) },
                    }))
                  }
                  aria-label="Sensibilité ISO"
                  className="w-full accent-[#E5A032] h-1 bg-neutral-700 rounded cursor-pointer"
                />
              )}

              {selectedProTab === 'S' && !sim.proParams.autoShutter && (
                <input
                  type="range"
                  min={0}
                  max={100}
                  value={Math.round(
                    ((Math.log(Math.max(100_000, sim.proParams.shutterNs)) - Math.log(100_000)) /
                      (Math.log(10_000_000_000) - Math.log(100_000))) *
                      100
                  )}
                  onChange={(e) => {
                    const t = parseInt(e.target.value, 10) / 100;
                    const ns = Math.round(
                      Math.exp(Math.log(100_000) + t * (Math.log(10_000_000_000) - Math.log(100_000)))
                    );
                    setSim((cur) => ({ ...cur, proParams: { ...cur.proParams, shutterNs: ns } }));
                  }}
                  aria-label="Vitesse d’obturation"
                  className="w-full accent-[#E5A032] h-1 bg-neutral-700 rounded cursor-pointer"
                />
              )}

              {selectedProTab === 'MF' && !sim.proParams.autoFocus && canManualFocus && (
                <input
                  type="range"
                  min={0}
                  max={activeLens.minFocusDistance}
                  step={0.2}
                  value={Math.min(activeLens.minFocusDistance, sim.proParams.focusDistance)}
                  onChange={(e) =>
                    setSim((cur) => ({
                      ...cur,
                      proParams: { ...cur.proParams, focusDistance: parseFloat(e.target.value) },
                    }))
                  }
                  aria-label="Mise au point manuelle"
                  className="w-full accent-[#E5A032] h-1 bg-neutral-700 rounded cursor-pointer"
                />
              )}

              {selectedProTab === 'WB' && !sim.proParams.autoWb && (
                <input
                  type="range"
                  min={2500}
                  max={8500}
                  step={100}
                  value={sim.proParams.wbKelvin}
                  onChange={(e) =>
                    setSim((cur) => ({
                      ...cur,
                      proParams: { ...cur.proParams, wbKelvin: parseInt(e.target.value, 10) },
                    }))
                  }
                  aria-label="Balance des blancs Kelvin"
                  className="w-full accent-[#E5A032] h-1 bg-neutral-700 rounded cursor-pointer"
                />
              )}
            </div>
          )}

          {/* ModeCarousel */}
          <div
            className="bg-[#0B0D10] px-2.5 py-2 flex items-center justify-between gap-2 overflow-x-auto border-t border-white/[0.04]"
            role="tablist"
            aria-label="Modes caméra"
          >
            {SIM_MODES.map((m) => {
              const selected = m.id === sim.mode;
              return (
                <button
                  key={m.id}
                  type="button"
                  role="tab"
                  aria-selected={selected}
                  onClick={() => handleSelectMode(m.id)}
                  className={`py-1 text-[11px] whitespace-nowrap shrink-0 transition-colors ${
                    selected
                      ? 'text-[#E5A032] font-bold'
                      : 'text-neutral-400 font-medium hover:text-neutral-200'
                  }`}
                >
                  {m.label}
                </button>
              );
            })}
          </div>

          {/* ShutterDock */}
          <div className="bg-[#0B0D10] px-7 pt-3 pb-4 flex items-center justify-between">
            {/* Last shot thumbnail */}
            <button
              type="button"
              onClick={() => shots[0] && setPreviewShot(shots[0])}
              disabled={shots.length === 0}
              aria-label="Ouvrir la dernière photo simulée"
              className="w-11 h-11 rounded-full overflow-hidden border border-white/[0.18] bg-[#161B22] flex items-center justify-center shrink-0 disabled:opacity-45"
            >
              {shots[0] ? (
                <img
                  src={SCENE_ASSETS[shots[0].sceneKey].src}
                  alt="Dernière capture simulée"
                  referrerPolicy="no-referrer"
                  className="w-full h-full object-cover"
                  style={{ filter: shots[0].cssFilter }}
                />
              ) : (
                <Camera className="w-4 h-4 text-neutral-500" />
              )}
            </button>

            {/* Primary shutter button */}
            <button
              type="button"
              onClick={handleShutter}
              aria-label={
                sim.mode === 'VIDEO'
                  ? sim.isRecording
                    ? 'Arrêter la vidéo simulée'
                    : 'Démarrer la vidéo simulée'
                  : 'Prendre une photo simulée'
              }
              className="w-16 h-16 rounded-full border-[3px] border-white p-1 flex items-center justify-center active:scale-95 transition-transform"
            >
              <span
                className={`w-full h-full rounded-full flex items-center justify-center transition-colors ${
                  sim.mode === 'VIDEO' ? 'bg-[#DC2626]' : 'bg-white'
                }`}
              >
                {sim.isRecording && <Square className="w-5 h-5 text-white fill-white" />}
              </span>
            </button>

            {/* Switch rear / front camera */}
            <button
              type="button"
              onClick={handleToggleFront}
              aria-label={sim.isFrontCamera ? 'Passer à la caméra arrière' : 'Passer en selfie'}
              className="w-11 h-11 rounded-full bg-[#1C222B] hover:bg-[#252D39] flex items-center justify-center shrink-0 transition-colors"
            >
              <RefreshCw className="w-5 h-5 text-neutral-100" />
            </button>
          </div>

          {/* Android bottom gesture bar */}
          <div className="bg-[#0B0D10] pb-2 flex justify-center" aria-hidden="true">
            <span className="w-24 h-1 rounded-full bg-white/30" />
          </div>
        </div>
      </div>

      {/* Right Column: Clean Unboxed UI Structure Inspector */}
      <div className="lg:col-span-7 space-y-7">
        <div className="border-b border-white/[0.08] pb-5">
          <p className="text-xs text-neutral-400">
            Simulation d’interface · Sans caméra réelle
          </p>
          <h1 className="mt-1.5 text-3xl font-semibold tracking-tight text-neutral-50 [text-wrap:balance]">
            Organisation de l’écran TucanaCam
          </h1>
          <p className="mt-2 text-sm leading-relaxed text-neutral-400 max-w-2xl">
            Testez la disposition exacte des boutons, barres de zoom, tiroirs contextuels et déclencheurs de l’application Android sur des photos fixes modèles.
          </p>
        </div>

        {/* Fixed model scene chooser */}
        <div className="space-y-2.5">
          <h2 className="text-sm font-semibold text-neutral-200">Image fixe modèle</h2>
          <div className="flex flex-wrap gap-2">
            <button
              type="button"
              onClick={() => setSim((cur) => ({ ...cur, selectedSceneOverride: null }))}
              className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                sim.selectedSceneOverride === null
                  ? 'bg-[#E5A032] text-[#0B0D10]'
                  : 'bg-[#14181F] text-neutral-300 hover:text-white'
              }`}
            >
              Auto selon mode
            </button>
            {(Object.keys(SIM_SCENES) as SimSceneKey[]).map((key) => {
              const active = sim.selectedSceneOverride === key;
              return (
                <button
                  key={key}
                  type="button"
                  onClick={() => setSim((cur) => ({ ...cur, selectedSceneOverride: key }))}
                  className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap ${
                    active
                      ? 'bg-[#E5A032] text-[#0B0D10]'
                      : 'bg-[#14181F] text-neutral-300 hover:text-white'
                  }`}
                >
                  {SIM_SCENES[key].label}
                </button>
              );
            })}
          </div>
        </div>

        {/* Active lens & sensor facts (unboxed hairline rows) */}
        <div className="grid grid-cols-2 sm:grid-cols-3 gap-x-6 gap-y-4 border-y border-white/[0.08] py-5">
          <div>
            <p className="text-xs text-neutral-400">Mode actif</p>
            <p className="mt-1 text-base font-semibold text-[#E5A032]">{modeSpec.label}</p>
          </div>
          <div>
            <p className="text-xs text-neutral-400">Capteur sollicité</p>
            <p className="mt-1 text-sm font-mono tabular-nums text-neutral-100">
              {activeLens.sensorName}
            </p>
          </div>
          <div>
            <p className="text-xs text-neutral-400">Résolution sortie</p>
            <p className="mt-1 text-sm font-mono tabular-nums text-neutral-100">
              {activeLens.resolutionLabel}
            </p>
          </div>
          <div>
            <p className="text-xs text-neutral-400">Focale éq. 35 mm</p>
            <p className="mt-1 text-sm font-mono tabular-nums text-neutral-100">
              {activeLens.equiv35mm} mm · f/{activeLens.aperture.toFixed(2)}
            </p>
          </div>
          <div>
            <p className="text-xs text-neutral-400">Recadrage capteur</p>
            <p className="mt-1 text-sm font-mono tabular-nums text-neutral-100">
              {activeLens.cropFactor.toFixed(2)}× interne
            </p>
          </div>
          <div>
            <p className="text-xs text-neutral-400">Capacités</p>
            <p className="mt-1 text-xs font-mono text-neutral-200">
              {activeLens.hasOis ? 'OIS' : 'Sans OIS'} · {activeLens.supportsRaw ? 'RAW' : 'JPEG seul'}
            </p>
          </div>
        </div>

        {/* Layout rules for current mode */}
        <div className="space-y-3">
          <h2 className="text-sm font-semibold text-neutral-200">
            Organisation affichée en mode {modeSpec.label}
          </h2>
          <ul className="space-y-2 text-sm text-neutral-300 leading-relaxed list-disc pl-5">
            {modeSpec.uiRules.map((rule) => (
              <li key={rule}>{rule}</li>
            ))}
          </ul>
          <p className="text-xs text-neutral-400 pt-1">
            Référence MIUI : {modeSpec.miuiNote}
          </p>
        </div>

        {/* Captured simulated gallery strip */}
        <div className="border-t border-white/[0.08] pt-5 space-y-3">
          <div className="flex items-center justify-between gap-4">
            <h2 className="text-sm font-semibold text-neutral-200">
              Prises simulées ({shots.length})
            </h2>
            {shots.length > 0 && (
              <button
                type="button"
                onClick={() => setShots([])}
                className="text-xs text-neutral-400 hover:text-neutral-200 transition-colors"
              >
                Effacer la galerie
              </button>
            )}
          </div>

          {shots.length === 0 ? (
            <p className="text-xs text-neutral-500">
              Appuyez sur le déclencheur blanc dans le téléphone pour tester l’enregistrement simulé et le filigrane TucanaCam.
            </p>
          ) : (
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
              {shots.map((shot) => (
                <button
                  key={shot.id}
                  type="button"
                  onClick={() => setPreviewShot(shot)}
                  className="text-left group rounded-lg overflow-hidden bg-[#12161C] border border-white/[0.07] hover:border-[#E5A032]/60 transition-colors"
                >
                  <div className="aspect-[3/4] overflow-hidden bg-black">
                    <img
                      src={SCENE_ASSETS[shot.sceneKey].src}
                      alt={`Capture simulée ${shot.modeLabel}`}
                      referrerPolicy="no-referrer"
                      className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-200"
                      style={{
                        filter: shot.cssFilter,
                        transform: `scale(${shot.scale})${shot.mirrored ? ' scaleX(-1)' : ''}`,
                        transformOrigin: shot.origin,
                      }}
                    />
                  </div>
                  <div className="p-2 text-[10px] font-mono text-neutral-300 tabular-nums space-y-0.5">
                    <div className="text-neutral-100 truncate">
                      {shot.modeLabel} · {shot.lensLabel}
                    </div>
                    <div className="text-neutral-500">{shot.resolution}</div>
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>
      </div>

      {/* Simulated photo preview modal */}
      {previewShot && (
        <div
          className="fixed inset-0 z-50 bg-black/80 backdrop-blur-sm flex items-center justify-center p-4"
          role="dialog"
          aria-label="Aperçu de la photo simulée"
          onClick={() => setPreviewShot(null)}
        >
          <div
            className="w-full max-w-md bg-[#0C0E12] border border-white/[0.12] rounded-xl overflow-hidden shadow-2xl"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="flex items-center justify-between px-4 py-3 border-b border-white/[0.08]">
              <span className="text-xs font-mono text-neutral-200">
                {previewShot.modeLabel} · ID {previewShot.cameraId} · {previewShot.resolution}
              </span>
              <button
                type="button"
                onClick={() => setPreviewShot(null)}
                aria-label="Fermer l’aperçu"
                className="text-neutral-400 hover:text-white p-1"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="aspect-[3/4] overflow-hidden bg-black">
              <img
                src={SCENE_ASSETS[previewShot.sceneKey].src}
                alt={`Aperçu ${previewShot.modeLabel}`}
                referrerPolicy="no-referrer"
                className="w-full h-full object-cover"
                style={{
                  filter: previewShot.cssFilter,
                  transform: `scale(${previewShot.scale})${previewShot.mirrored ? ' scaleX(-1)' : ''}`,
                  transformOrigin: previewShot.origin,
                }}
              />
            </div>
            {previewShot.watermark && (
              <div className="bg-[#0C0E12] px-4 py-2.5 flex items-center justify-between text-[11px] border-t border-white/[0.06] tabular-nums">
                <span className="font-semibold text-neutral-100">
                  TucanaCam · {previewShot.lensLabel}
                </span>
                <span className="font-mono text-neutral-400">
                  {previewShot.focalMm.toFixed(2)}mm · f/{previewShot.aperture.toFixed(2)} · {previewShot.isoText}
                </span>
              </div>
            )}
          </div>
        </div>
      )}
    </section>
  );
}
