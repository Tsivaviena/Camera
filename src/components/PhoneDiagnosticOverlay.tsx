import { type SimLensResolution } from '../utils/cameraSim';

interface PhoneDiagnosticOverlayProps {
  activeLens: SimLensResolution;
  modeName: string;
  onClose: () => void;
}

const SIM_CAMERAS = [
  { id: '0', role: 0, label: 'MAIN', focal: '6.74mm', res: '6016×4512', note: '108 MP QCFA' },
  { id: '1', role: 1, label: 'FRONT', focal: '3.85mm', res: '3280×2464', note: 'Selfie 32 MP' },
  { id: '2', role: 20, label: 'TELE_2X', focal: '8.16mm', res: '4032×3024', note: '50 mm Portrait' },
  { id: '3', role: 21, label: 'ULTRA_WIDE', focal: '2.35mm', res: '5184×3880', note: '0.65× réelle' },
  { id: '4', role: 22, label: 'MACRO', focal: '1.94mm', res: '1600×1200', note: '2 cm · 2 MP' },
  { id: '5', role: 23, label: 'TELE_5X', focal: '8.74mm', res: '3264×2448', note: '3.79× réelle' },
];

export function PhoneDiagnosticOverlay({
  activeLens,
  modeName,
  onClose,
}: PhoneDiagnosticOverlayProps) {
  return (
    <div
      className="absolute inset-0 z-40 bg-[#0B0D10]/90 p-3 flex flex-col"
      role="dialog"
      aria-label="Diagnostic HAL simulé"
    >
      <div className="flex-1 bg-[#14181F] border border-white/[0.1] rounded-xl p-3.5 flex flex-col overflow-hidden text-[#F2F4F7]">
        <div className="flex items-start justify-between gap-2">
          <div>
            <h3 className="text-sm font-semibold">Diagnostic HAL Tucana</h3>
            <p className="text-[10px] text-neutral-400">
              Simulation UI · Xiaomi MiCC9 Pro (tucana)
            </p>
          </div>
          <span className="text-[10px] font-mono text-[#E5A032] shrink-0">
            {modeName}
          </span>
        </div>

        <div className="mt-2.5 text-[10px] font-mono text-neutral-300 space-y-0.5 border-y border-white/[0.08] py-2 tabular-nums">
          <p>
            Actif : ID {activeLens.cameraId} · {activeLens.lensLabel} · {activeLens.pipelineLabel}
          </p>
          <p className="text-emerald-400">
            VendorTag : OK (mode aperçu simulé) · Aucun flux caméra réel
          </p>
          <p className="text-neutral-400">
            Orientation JPEG : 90° corrigée · 108 MP verrouillé ID 0
          </p>
        </div>

        <div className="mt-2.5 flex-1 overflow-y-auto space-y-1.5 pr-1">
          <p className="text-[10px] font-semibold text-[#E5A032]">
            6 capteurs physiques détectés
          </p>
          {SIM_CAMERAS.map((cam) => {
            const isActive = cam.id === activeLens.cameraId;
            return (
              <div
                key={cam.id}
                className={`text-[10px] font-mono tabular-nums px-2 py-1.5 rounded-md border ${
                  isActive
                    ? 'border-[#E5A032]/70 bg-[#E5A032]/10 text-neutral-50'
                    : 'border-white/[0.06] bg-[#0B0D10]/70 text-neutral-300'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <span>
                    ID {cam.id} · {cam.label} (rôle {cam.role})
                  </span>
                  <span className="text-neutral-400">{cam.focal}</span>
                </div>
                <div className="text-neutral-400 mt-0.5">
                  {cam.res} · {cam.note}
                </div>
              </div>
            );
          })}
          <p className="pt-2 text-[10px] text-neutral-400 leading-relaxed">
            Cet écran reproduit la feuille de diagnostic de <span className="font-mono text-neutral-300">CameraScreen.kt</span> sans accéder à la webcam ni aux capteurs de l’ordinateur.
          </p>
        </div>

        <button
          type="button"
          onClick={onClose}
          className="mt-3 w-full py-2 rounded-lg bg-[#0B0D10] hover:bg-black text-xs font-medium text-neutral-100 border border-white/[0.1] transition-colors"
        >
          Fermer
        </button>
      </div>
    </div>
  );
}
