import { useState } from 'react';
import {
  TUCANA_DEVICES,
  computeOpticalMetrics,
  resolveTucanaZoom,
} from '../utils/tucanaOptics';

const QUICK_STOPS = [0.6, 1.0, 2.0, 3.7, 5.0, 10.0, 20.0, 50.0];

export function OpticsView() {
  const [useSat, setUseSat] = useState(false);
  const [isVideo, setIsVideo] = useState(false);
  const [zoom, setZoom] = useState(1.0);
  const [deviceFilter, setDeviceFilter] = useState<'all' | 'physical' | 'logical'>('all');

  const effectiveMax = useSat ? 50 : 10;
  const clampedZoom = Math.min(zoom, effectiveMax);
  const resolution = resolveTucanaZoom(clampedZoom, useSat, isVideo);

  // Relative FOV box scaling compared to Ultra Wide (108 deg)
  const fovRatio = Math.max(0.08, Math.min(1, resolution.effectiveDfovDeg / 108));
  const rectW = 280 * fovRatio;
  const rectH = 210 * fovRatio;
  const rectX = (320 - rectW) / 2;
  const rectY = (240 - rectH) / 2;

  const filteredDevices = TUCANA_DEVICES.filter((d) => {
    if (deviceFilter === 'physical') return d.logicalType === 0;
    if (deviceFilter === 'logical') return d.logicalType !== 0;
    return true;
  });

  return (
    <section className="space-y-10" aria-label="Banc optique et inventaire des 15 caméras Tucana">
      <div className="border-b border-white/[0.08] pb-6 flex flex-col gap-4 md:flex-row md:items-end md:justify-between">
        <div className="max-w-2xl">
          <h1 className="text-3xl font-semibold tracking-tight text-neutral-100 [text-wrap:balance]">
            Banc optique & zoom continu
          </h1>
          <p className="mt-2 text-sm leading-relaxed text-neutral-400">
            Simulez la sélection réelle de capteur entre 0.6x et 50x selon les seuils extraits de votre analyse Tucana.
          </p>
        </div>

        <div className="inline-flex items-center gap-1 rounded-lg bg-[#14181F] p-1 border border-white/[0.08] self-start">
          <button
            onClick={() => {
              setUseSat(false);
              if (zoom > 10) setZoom(10);
            }}
            className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
              !useSat ? 'bg-[#E5A032] text-[#0B0D10]' : 'text-neutral-300 hover:text-white'
            }`}
          >
            Repli public (10x)
          </button>
          <button
            onClick={() => setUseSat(true)}
            className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
              useSat ? 'bg-[#E5A032] text-[#0B0D10]' : 'text-neutral-300 hover:text-white'
            }`}
          >
            SAT HAL (50x)
          </button>
          {useSat && (
            <button
              onClick={() => setIsVideo((v) => !v)}
              className="px-3 py-1.5 text-xs font-medium rounded-md text-neutral-200 hover:bg-white/[0.06] whitespace-nowrap shrink-0"
            >
              {isVideo ? 'Flux Vidéo (ID 8)' : 'Flux Photo (ID 6)'}
            </button>
          )}
        </div>
      </div>

      {/* Interactive Zoom Bench */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-stretch">
        <div className="lg:col-span-7 bg-[#12161C] border border-white/[0.08] rounded-xl p-6 flex flex-col justify-between gap-6">
          <div className="flex items-center justify-between gap-4">
            <div>
              <p className="text-xs text-neutral-400">Facteur demandé</p>
              <p
                className="text-4xl font-semibold text-[#E5A032] font-mono tabular-nums mt-0.5"
                data-testid="active-zoom-readout"
              >
                {resolution.requestedRatio.toFixed(1)}x
              </p>
            </div>
            <div className="text-right">
              <p className="text-xs text-neutral-400">Périphérique actif</p>
              <p
                className="text-lg font-medium text-neutral-100 font-mono tabular-nums mt-0.5"
                data-testid="active-camera-id"
              >
                ID {resolution.cameraId} · {resolution.label}
              </p>
            </div>
          </div>

          <div className="space-y-4">
            <label htmlFor="zoom-slider" className="sr-only">
              Curseur de zoom continu
            </label>
            <input
              id="zoom-slider"
              type="range"
              min={0.6}
              max={effectiveMax}
              step={0.1}
              value={clampedZoom}
              onChange={(e) => setZoom(parseFloat(e.target.value))}
              className="w-full accent-[#E5A032] h-1.5 bg-neutral-800 rounded-lg cursor-pointer"
            />
            <div className="flex flex-wrap gap-2">
              {QUICK_STOPS.filter((s) => s <= effectiveMax).map((stop) => {
                const active = Math.abs(clampedZoom - stop) < 0.06;
                return (
                  <button
                    key={stop}
                    onClick={() => setZoom(stop)}
                    className={`px-3 py-1.5 text-xs font-mono tabular-nums rounded-md border transition-colors whitespace-nowrap shrink-0 ${
                      active
                        ? 'border-[#E5A032] bg-[#E5A032]/15 text-[#E5A032]'
                        : 'border-white/[0.08] bg-[#0B0D10] text-neutral-300 hover:border-white/25 hover:text-white'
                    }`}
                  >
                    {stop}x
                  </button>
                );
              })}
            </div>
          </div>

          <div className="grid grid-cols-2 sm:grid-cols-[1.75fr_1fr_1fr_1fr] gap-4 border-t border-white/[0.07] pt-5">
            <div>
              <p className="text-xs text-neutral-400">Capteur</p>
              <p className="text-sm font-medium text-neutral-100 mt-1" title={resolution.sensor}>
                {resolution.sensor}
              </p>
            </div>
            <div>
              <p className="text-xs text-neutral-400">Équiv. 35 mm</p>
              <p className="text-sm font-mono tabular-nums text-neutral-100 mt-1">
                {resolution.equiv35mm} mm
              </p>
            </div>
            <div>
              <p className="text-xs text-neutral-400">Angle diagonal</p>
              <p className="text-sm font-mono tabular-nums text-neutral-100 mt-1">
                {resolution.effectiveDfovDeg}°
              </p>
            </div>
            <div>
              <p className="text-xs text-neutral-400">Crop interne</p>
              <p className="text-sm font-mono tabular-nums text-neutral-100 mt-1">
                {resolution.effectiveDeviceZoom.toFixed(2)}x
              </p>
            </div>
          </div>

          <p className="text-xs text-neutral-400 leading-relaxed">
            {resolution.switchingNote}
          </p>
        </div>

        {/* SVG Optical FOV diagram */}
        <div className="lg:col-span-5 bg-[#12161C] border border-white/[0.08] rounded-xl p-6 flex flex-col items-center justify-center">
          <p className="text-xs text-neutral-400 self-start mb-4">
            Cadre optique relatif (référence 0.6x = 108°)
          </p>
          <svg
            viewBox="0 0 320 240"
            className="w-full max-w-[360px] h-auto rounded-lg bg-[#0B0D10] border border-white/[0.06]"
            role="img"
            aria-label={`Champ couvert à ${resolution.requestedRatio}x soit ${resolution.effectiveDfovDeg} degrés`}
          >
            {/* Outer reference frame */}
            <rect x="20" y="15" width="280" height="210" fill="none" stroke="rgba(255,255,255,0.12)" strokeDasharray="4 4" />
            {/* Rule of thirds */}
            <line x1="113.3" y1="15" x2="113.3" y2="225" stroke="rgba(255,255,255,0.05)" />
            <line x1="206.6" y1="15" x2="206.6" y2="225" stroke="rgba(255,255,255,0.05)" />
            <line x1="20" y1="85" x2="300" y2="85" stroke="rgba(255,255,255,0.05)" />
            <line x1="20" y1="155" x2="300" y2="155" stroke="rgba(255,255,255,0.05)" />
            {/* Active FOV crop */}
            <rect
              x={rectX}
              y={rectY}
              width={rectW}
              height={rectH}
              fill="rgba(229,160,50,0.10)"
              stroke="#E5A032"
              strokeWidth="1.5"
            />
            <text
              x="160"
              y="214"
              textAnchor="middle"
              fill="#9AA3B2"
              fontSize="10"
              fontFamily="JetBrains Mono, monospace"
            >
              ID {resolution.cameraId} · {resolution.equiv35mm} mm eq. · {resolution.effectiveDfovDeg}°
            </text>
          </svg>
        </div>
      </div>

      {/* 15 HAL Devices Table */}
      <div className="space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
          <h2 className="text-lg font-semibold text-neutral-100">
            Inventaire HAL Tucana (15 identifiants)
          </h2>
          <div className="inline-flex items-center gap-1 rounded-lg bg-[#14181F] p-1 border border-white/[0.08] self-start">
            {(
              [
                { id: 'all', label: 'Tous (15)' },
                { id: 'physical', label: 'Physiques (6)' },
                { id: 'logical', label: 'Logiques (9)' },
              ] as const
            ).map((t) => (
              <button
                key={t.id}
                onClick={() => setDeviceFilter(t.id)}
                className={`px-3 py-1 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
                  deviceFilter === t.id ? 'bg-[#E5A032] text-[#0B0D10]' : 'text-neutral-300 hover:text-white'
                }`}
              >
                {t.label}
              </button>
            ))}
          </div>
        </div>

        <div className="overflow-x-auto border border-white/[0.08] rounded-xl bg-[#12161C]">
          <table className="w-full text-left border-collapse text-xs">
            <thead>
              <tr className="border-b border-white/[0.08] text-neutral-400">
                <th className="py-3 px-4 font-medium">ID</th>
                <th className="py-3 px-4 font-medium">Rôle</th>
                <th className="py-3 px-4 font-medium">Nom</th>
                <th className="py-3 px-4 font-medium">Capteur / Base</th>
                <th className="py-3 px-4 font-medium text-right">Focale</th>
                <th className="py-3 px-4 font-medium text-right">Ouverture</th>
                <th className="py-3 px-4 font-medium text-right">Résolution</th>
                <th className="py-3 px-4 font-medium text-right">dFOV</th>
                <th className="py-3 px-4 font-medium text-right">Zoom max</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-white/[0.05]">
              {filteredDevices.map((d) => {
                const m = computeOpticalMetrics(d);
                return (
                  <tr key={d.id} className="hover:bg-white/[0.025] transition-colors">
                    <td className="py-2.5 px-4 font-mono tabular-nums text-[#E5A032] font-medium">{d.id}</td>
                    <td className="py-2.5 px-4 font-mono tabular-nums text-neutral-300">{d.roleId}</td>
                    <td className="py-2.5 px-4 text-neutral-100 font-medium whitespace-nowrap">
                      {d.label}
                      {d.hasOis && <span className="ml-2 text-emerald-400 font-normal">OIS</span>}
                    </td>
                    <td className="py-2.5 px-4 text-neutral-300 whitespace-nowrap">{d.sensor}</td>
                    <td className="py-2.5 px-4 font-mono tabular-nums text-right text-neutral-200">{d.focalMm.toFixed(2)} mm</td>
                    <td className="py-2.5 px-4 font-mono tabular-nums text-right text-neutral-200">f/{d.aperture.toFixed(2)}</td>
                    <td className="py-2.5 px-4 font-mono tabular-nums text-right text-neutral-200 whitespace-nowrap">
                      {d.pixelW}×{d.pixelH}
                    </td>
                    <td className="py-2.5 px-4 font-mono tabular-nums text-right text-neutral-200">{m.dfovDeg.toFixed(1)}°</td>
                    <td className="py-2.5 px-4 font-mono tabular-nums text-right text-neutral-200">{d.maxZoom}x</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </div>
    </section>
  );
}
